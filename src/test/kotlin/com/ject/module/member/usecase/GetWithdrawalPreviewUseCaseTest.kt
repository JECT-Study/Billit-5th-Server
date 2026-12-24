package com.ject.module.member.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.member.domain.WithdrawalPreviewResult
import com.ject.module.settlement.domain.SettlementBalance
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementTotal
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.util.UUID

class GetWithdrawalPreviewUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var settlementRepository: SettlementRepository

    @Autowired
    private lateinit var getWithdrawalPreviewUseCase: GetWithdrawalPreviewUseCase

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM transfer WHERE trip_id = ?", id)
                jdbc.update(
                    "DELETE FROM settlement_expense_share WHERE settlement_expense_id IN (SELECT id FROM settlement_expense WHERE trip_id = ?)",
                    id,
                )
                jdbc.update("DELETE FROM settlement_expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM settlement_total WHERE settlement_id IN (SELECT id FROM settlement WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM settlement_balance WHERE settlement_id IN (SELECT id FROM settlement WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { jdbc.update("DELETE FROM member WHERE id = ?", it) }
            memberIds.clear()
        }

        test("진행 중인 정산에서 수령을 확인하지 않은 송금 관계만 여행별로 세고, 회원이 관리자인 여행을 함께 반환한다") {
            // given
            val me = createMember("ACTIVE")
            val other = createMember("ACTIVE")
            val third = createMember("ACTIVE")

            val created = createTrip("오사카 여행")
            val myAdmin = addTripMember(created, me, "ADMIN")
            val otherInCreated = addTripMember(created, other, "MEMBER")
            val thirdInCreated = addTripMember(created, third, "MEMBER")
            val inProgress = createSettlement(created, "IN_PROGRESS")
            insertTransfer(created, inProgress, otherInCreated, myAdmin, received = false)
            insertTransfer(created, inProgress, myAdmin, thirdInCreated, received = false)
            insertTransfer(created, inProgress, thirdInCreated, myAdmin, received = true)
            insertTransfer(created, inProgress, otherInCreated, thirdInCreated, received = false)

            val joined = createTrip("도쿄 여행")
            addTripMember(joined, other, "ADMIN")
            val meInJoined = addTripMember(joined, me, "MEMBER")
            val otherInJoined = checkNotNull(findTripMemberId(joined, other))
            insertTransfer(joined, createSettlement(joined, "IN_PROGRESS"), meInJoined, otherInJoined, received = false)
            insertTransfer(joined, createSettlement(joined, "COMPLETED"), meInJoined, otherInJoined, received = false)
            insertTransfer(joined, createSettlement(joined, "CANCELED"), meInJoined, otherInJoined, received = false)

            val settledOnly = createTrip("파리 여행")
            val meInSettled = addTripMember(settledOnly, me, "ADMIN")
            val otherInSettled = addTripMember(settledOnly, other, "MEMBER")
            insertTransfer(settledOnly, createSettlement(settledOnly, "IN_PROGRESS"), meInSettled, otherInSettled, received = true)

            // when
            val result = getWithdrawalPreviewUseCase.get(me)

            // then
            result shouldBe
                WithdrawalPreviewResult(
                    incompleteTrips =
                        listOf(
                            WithdrawalPreviewResult.IncompleteTrip(created, "오사카 여행", 2),
                            WithdrawalPreviewResult.IncompleteTrip(joined, "도쿄 여행", 1),
                        ),
                    affectedCreatedTripIds = listOf(created, settledOnly),
                )
        }

        test("나갔거나 삭제된 여행은 정산이 끝난 여행까지 센 번호 이름으로 반환한다") {
            // given
            val me = createMember("ACTIVE")
            val other = createMember("ACTIVE")
            val (left, deleted, joined, settledLeft) =
                listOf("도쿄 여행", "파리 여행", "오사카 여행", "교토 여행").map { name ->
                    val trip = createTrip(name)
                    val admin = addTripMember(trip, other, "ADMIN")
                    val mine = addTripMember(trip, me, "MEMBER")
                    val settlement = createSettlement(trip, "IN_PROGRESS")
                    includeExpense(trip, settlement, payer = admin, share = mine)
                    saveResult(settlement, "KRW", total = 100, expenseCount = 1, paid = mapOf(admin to 100L), shared = mapOf(mine to 100L))
                    insertTransfer(trip, settlement, mine, admin, received = false)
                    trip
                }
            jdbc.update("UPDATE transfer SET received_at = now() WHERE trip_id = ?", settledLeft)
            // 정산이 끝난 여행에서 먼저 나가 1번을 받으므로, 미완료 여행은 2번입니다.
            listOf(settledLeft, left).forEach {
                jdbc.update("UPDATE trip_member SET status = 'LEFT', left_at = now() WHERE trip_id = ? AND member_id = ?", it, me)
            }
            jdbc.update("UPDATE trip SET deleted_at = now() WHERE id = ?", deleted)

            // when
            val result = getWithdrawalPreviewUseCase.get(me)

            // then
            result.incompleteTrips shouldBe
                listOf(
                    WithdrawalPreviewResult.IncompleteTrip(left, "나간 여행방 2", 1),
                    WithdrawalPreviewResult.IncompleteTrip(deleted, "삭제된 여행방 1", 1),
                    WithdrawalPreviewResult.IncompleteTrip(joined, "오사카 여행", 1),
                )
        }

        test("참여한 여행이 없으면 두 목록 모두 비어 있다") {
            // given
            val me = createMember("ACTIVE")

            // when
            val result = getWithdrawalPreviewUseCase.get(me)

            // then
            result shouldBe WithdrawalPreviewResult(incompleteTrips = emptyList(), affectedCreatedTripIds = emptyList())
        }

        test("가입을 마친 회원이 아니면 401이다") {
            // given
            val withdrawn = createMember("WITHDRAWN")

            // when
            val exception = shouldThrow<BusinessException> { getWithdrawalPreviewUseCase.get(withdrawn) }

            // then
            exception.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
        }
    }

    private fun createMember(status: String): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, social_provider_user_id, nickname, status, withdrawn_at, " +
                        "created_at, updated_at) VALUES ('GOOGLE', ?, '여행하는고래', ?::member_status, " +
                        "CASE WHEN ? = 'WITHDRAWN' THEN now() END, now(), now()) RETURNING id",
                    Long::class.java,
                    UUID.randomUUID().toString(),
                    status,
                    status,
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun createTrip(name: String): Long {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES (?, '2026-11-05', '2026-11-07', 'JP', 'JPY', 4, 'CONFIRMED', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    name,
                    key.toString().replace("-", "").take(20),
                    key,
                ),
            )
        tripIds.add(tripId)
        return tripId
    }

    private fun addTripMember(
        tripId: Long,
        memberId: Long,
        role: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?::trip_member_role, 'MEMBER', now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                memberId,
                "회원$memberId",
                role,
            ),
        )

    private fun findTripMemberId(
        tripId: Long,
        memberId: Long,
    ): Long? = jdbc.queryForObject("SELECT id FROM trip_member WHERE trip_id = ? AND member_id = ?", Long::class.java, tripId, memberId)

    private fun createSettlement(
        tripId: Long,
        status: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, status, settlement_method, settlement_currency, created_at, updated_at) " +
                    "VALUES (?, ?::settlement_status, 'SINGLE_CURRENCY', 'KRW', now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                status,
            ),
        )

    /** 확정할 때처럼 정산 통화 하나의 총액과 참여자 ID별 결제액 [paid]와 부담액 [shared]를 저장합니다. 금액은 통화의 최소 단위 정수입니다. */
    private fun saveResult(
        settlementId: Long,
        currency: String,
        total: Long,
        expenseCount: Int,
        paid: Map<Long, Long>,
        shared: Map<Long, Long>,
    ) {
        settlementRepository.saveSettlementResult(
            totals = listOf(SettlementTotal(settlementId, currency, total, expenseCount)),
            balances =
                (paid.keys + shared.keys).map {
                    SettlementBalance(settlementId, it, currency, paidAmount = paid[it] ?: 0, shareAmount = shared[it] ?: 0)
                },
        )
    }

    /** [payer]가 결제하고 [share]가 부담한 100원 지출을 넣고, 확정할 때처럼 정산의 포함 지출과 부담액 스냅샷으로 복사합니다. */
    private fun includeExpense(
        tripId: Long,
        settlementId: Long,
        payer: Long,
        share: Long,
    ) {
        val expenseId =
            jdbc.queryForObject(
                "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, " +
                    "currency, paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, " +
                    "exchange_rate_source, krw_amount, settlement_id, created_at, updated_at) " +
                    "VALUES (?, ?, '식사', 'EQUAL', 100, 0, 100, 'KRW', '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', 100, ?, now(), now()) " +
                    "RETURNING id",
                Long::class.java,
                tripId,
                UUID.randomUUID(),
                payer,
                payer,
                settlementId,
            )
        val settlementExpenseId =
            jdbc.queryForObject(
                "INSERT INTO settlement_expense (settlement_id, trip_id, expense_id, name, paid_date, payment_method, " +
                    "payer_trip_member_id, currency, amount, exchange_rate, krw_amount, created_at, updated_at) " +
                    "SELECT settlement_id, trip_id, id, name, paid_date, payment_method, payer_trip_member_id, currency, amount, " +
                    "exchange_rate, krw_amount, now(), now() FROM expense WHERE id = ? RETURNING id",
                Long::class.java,
                expenseId,
            )
        jdbc.update(
            "INSERT INTO settlement_expense_share (settlement_expense_id, trip_member_id, amount, krw_amount) VALUES (?, ?, 100, 100)",
            settlementExpenseId,
            share,
        )
    }

    private fun insertTransfer(
        tripId: Long,
        settlementId: Long,
        sender: Long,
        receiver: Long,
        received: Boolean,
    ) {
        jdbc.update(
            "INSERT INTO transfer (settlement_id, trip_id, sender_trip_member_id, receiver_trip_member_id, currency, amount, " +
                "received_at, created_at, updated_at) VALUES (?, ?, ?, ?, 'KRW', 100, CASE WHEN ? THEN now() END, now(), now())",
            settlementId,
            tripId,
            sender,
            receiver,
            received,
        )
    }
}
