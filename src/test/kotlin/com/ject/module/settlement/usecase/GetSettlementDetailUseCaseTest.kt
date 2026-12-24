package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.SettlementBalance
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementTotal
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

class GetSettlementDetailUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var settlementRepository: SettlementRepository

    @Autowired
    private lateinit var getSettlementDetailUseCase: GetSettlementDetailUseCase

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
                jdbc.update("DELETE FROM expense_share_amount WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM settlement_total WHERE settlement_id IN (SELECT id FROM settlement WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM settlement_balance WHERE settlement_id IN (SELECT id FROM settlement WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id -> jdbc.update("DELETE FROM member WHERE id = ?", id) }
            memberIds.clear()
        }

        test("발행 전 준비이거나 다른 여행의 정산이면 404로 응답한다") {
            // given
            val trip = createTrip()
            val otherTrip = createTrip()
            val draftId = insertSettlement(trip, "DRAFT", null, null)
            val deletedId = insertSettlement(trip, "COMPLETED", "SINGLE_CURRENCY", PUBLISHED_AT, deleted = true)
            includeExpense(trip, deletedId, "KRW", 12000, 12000, payer = trip.adminId, sharer = trip.recorderId)
            saveResult(
                deletedId,
                "KRW",
                total = 12000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 12000L),
                shared = mapOf(trip.recorderId to 12000L),
            )
            val otherTripSettlementId = insertSettlement(otherTrip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(otherTrip, otherTripSettlementId, "KRW", 12000, 12000, payer = otherTrip.adminId, sharer = otherTrip.recorderId)
            saveResult(
                otherTripSettlementId,
                "KRW",
                total = 12000,
                expenseCount = 1,
                paid = mapOf(otherTrip.adminId to 12000L),
                shared = mapOf(otherTrip.recorderId to 12000L),
            )

            // when
            val draft = shouldThrow<BusinessException> { getSettlementDetailUseCase.get(trip.adminMemberId, trip.tripId, draftId) }
            val deleted = shouldThrow<BusinessException> { getSettlementDetailUseCase.get(trip.adminMemberId, trip.tripId, deletedId) }
            val otherTripSettlement =
                shouldThrow<BusinessException> { getSettlementDetailUseCase.get(trip.adminMemberId, trip.tripId, otherTripSettlementId) }

            // then
            assertSoftly {
                draft.errorCode shouldBe CommonErrorCode.NOT_FOUND
                deleted.errorCode shouldBe CommonErrorCode.NOT_FOUND
                otherTripSettlement.errorCode shouldBe CommonErrorCode.NOT_FOUND
            }
        }

        test("정산서 조회 대상에서 탈퇴 회원을 빼고 잔액이 0인 결제자와 부담자는 담는다") {
            // given
            val trip = createTrip()
            val withdrawnId = addTripMember(trip.tripId, createMember(), "하준", "WITHDRAWN")
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            // 서연(비로그인)은 10,000원을 결제하고 자기 몫으로 모두 부담해 잔액이 0
            includeExpense(trip, settlementId, "KRW", 10000, 10000, payer = trip.guestId, sharer = trip.guestId)
            // 탈퇴한 하준이 결제하고 지훈이 부담
            includeExpense(trip, settlementId, "KRW", 20000, 20000, payer = withdrawnId, sharer = trip.recorderId)
            saveResult(
                settlementId,
                "KRW",
                total = 30000,
                expenseCount = 2,
                paid = mapOf(trip.guestId to 10000L, withdrawnId to 20000L),
                shared = mapOf(trip.guestId to 10000L, trip.recorderId to 20000L),
            )
            insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = withdrawnId, "KRW", 20000, received = false)

            // when
            val result = getSettlementDetailUseCase.get(trip.adminMemberId, trip.tripId, settlementId)

            // then
            assertSoftly {
                result.tripMemberIds shouldContainExactly listOf(trip.recorderId, trip.guestId)
                result.expenseCount shouldBe 2
                result.createdAt shouldBe PUBLISHED_AT
            }
        }

        test("송금인과 수령인이 모두 탈퇴한 송금 관계는 응답에서 뺀다") {
            // given
            val trip = createTrip()
            val withdrawnPayerId = addTripMember(trip.tripId, createMember(), "하준", "WITHDRAWN")
            val withdrawnSharerId = addTripMember(trip.tripId, createMember(), "서준", "WITHDRAWN")
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(trip, settlementId, "KRW", 20000, 20000, payer = withdrawnPayerId, sharer = withdrawnSharerId)
            includeExpense(trip, settlementId, "KRW", 10000, 10000, payer = trip.adminId, sharer = trip.recorderId)
            saveResult(
                settlementId,
                "KRW",
                total = 30000,
                expenseCount = 2,
                paid = mapOf(withdrawnPayerId to 20000L, trip.adminId to 10000L),
                shared = mapOf(withdrawnSharerId to 20000L, trip.recorderId to 10000L),
            )
            insertTransfer(trip, settlementId, sender = withdrawnSharerId, receiver = withdrawnPayerId, "KRW", 20000, received = false)
            val keptId =
                insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = trip.adminId, "KRW", 10000, received = false)

            // when
            val result = getSettlementDetailUseCase.get(trip.adminMemberId, trip.tripId, settlementId)

            // then
            result.transfers.map { it.transferId } shouldContainExactly listOf(keptId)
        }

        test("수령인이 나갔거나 탈퇴한 송금 관계는 수령 확인 불가로 반환하고 수령 확인 시각은 유지한다") {
            // given
            val trip = createTrip()
            val leftId = addTripMember(trip.tripId, createMember(), "도윤", "LEFT")
            val withdrawnId = addTripMember(trip.tripId, createMember(), "하준", "WITHDRAWN")
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(trip, settlementId, "KRW", 10000, 10000, payer = leftId, sharer = trip.recorderId)
            includeExpense(trip, settlementId, "KRW", 20000, 20000, payer = withdrawnId, sharer = trip.recorderId)
            includeExpense(trip, settlementId, "KRW", 30000, 30000, payer = trip.adminId, sharer = trip.recorderId)
            saveResult(
                settlementId,
                "KRW",
                total = 60000,
                expenseCount = 3,
                paid = mapOf(leftId to 10000L, withdrawnId to 20000L, trip.adminId to 30000L),
                shared = mapOf(trip.recorderId to 60000L),
            )
            val toLeftId = insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = leftId, "KRW", 10000, received = false)
            val toWithdrawnId =
                insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = withdrawnId, "KRW", 20000, received = true)
            val toAdminId =
                insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = trip.adminId, "KRW", 30000, received = false)

            // when
            val result = getSettlementDetailUseCase.get(trip.adminMemberId, trip.tripId, settlementId)

            // then
            val transfers = result.transfers.associateBy { it.transferId }
            assertSoftly {
                transfers.getValue(toLeftId).isReceivable shouldBe false
                transfers.getValue(toWithdrawnId).isReceivable shouldBe false
                transfers.getValue(toWithdrawnId).receivedAt shouldBe RECEIVED_AT
                transfers.getValue(toAdminId).isReceivable shouldBe true
                transfers.getValue(toAdminId).receivedAt shouldBe null
            }
        }

        test("송금 관계는 통화 순서와 송금 관계 ID 순으로 반환한다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "BY_CURRENCY", PUBLISHED_AT)
            includeExpense(trip, settlementId, "KRW", 30000, 30000, payer = trip.adminId, sharer = trip.recorderId)
            includeExpense(trip, settlementId, "USD", 1000, 14000, payer = trip.adminId, sharer = trip.recorderId)
            includeExpense(trip, settlementId, "CNY", 1000, 2000, payer = trip.adminId, sharer = trip.recorderId)
            includeExpense(trip, settlementId, "JPY", 3000, 27000, payer = trip.adminId, sharer = trip.guestId)
            saveResult(
                settlementId,
                "KRW",
                total = 30000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 30000L),
                shared = mapOf(trip.recorderId to 30000L),
            )
            saveResult(
                settlementId,
                "USD",
                total = 1000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 1000L),
                shared = mapOf(trip.recorderId to 1000L),
            )
            saveResult(
                settlementId,
                "CNY",
                total = 1000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 1000L),
                shared = mapOf(trip.recorderId to 1000L),
            )
            saveResult(
                settlementId,
                "JPY",
                total = 3000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 3000L),
                shared = mapOf(trip.guestId to 3000L),
            )
            // 문자열 순서(CNY, JPY, KRW, USD)와 다르게 저장
            val cnyId = insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = trip.adminId, "CNY", 1000, received = false)
            val usdId = insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = trip.adminId, "USD", 1000, received = false)
            val krwId =
                insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = trip.adminId, "KRW", 30000, received = false)
            val jpyId = insertTransfer(trip, settlementId, sender = trip.guestId, receiver = trip.adminId, "JPY", 3000, received = false)

            // when
            val result = getSettlementDetailUseCase.get(trip.adminMemberId, trip.tripId, settlementId)

            // then
            assertSoftly {
                result.transfers.map { it.transferId } shouldContainExactly listOf(krwId, jpyId, usdId, cnyId)
                result.totals.map { it.currency } shouldContainExactly
                    listOf(ExpenseCurrency.KRW, ExpenseCurrency.JPY, ExpenseCurrency.USD, ExpenseCurrency.CNY)
            }
        }
    }

    private fun insertSettlement(
        trip: TripFixture,
        status: String,
        settlementMethod: String?,
        createdAt: Instant?,
        deleted: Boolean = false,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, status, settlement_method, settlement_currency, preparation_lock_owner_trip_member_id, " +
                    "created_at, deleted_at, updated_at) " +
                    "VALUES (?, ?::settlement_status, ?::settlement_method, ?, ?, ?, ?, now()) RETURNING id",
                Long::class.java,
                trip.tripId,
                status,
                settlementMethod,
                if (settlementMethod == "SINGLE_CURRENCY") "KRW" else null,
                trip.adminId,
                createdAt?.let { Timestamp.from(it) },
                if (deleted) Timestamp.from(Instant.now()) else null,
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

    /** [payer]가 결제하고 [sharer] 혼자 부담한 지출을 넣고 정산에 포함합니다. 금액은 통화의 최소 단위 정수입니다. */
    private fun includeExpense(
        trip: TripFixture,
        settlementId: Long,
        currency: String,
        amount: Long,
        krwAmount: Long,
        payer: Long,
        sharer: Long,
    ) {
        val expenseId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, " +
                        "currency, paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, " +
                        "exchange_rate_source, krw_amount, settlement_id, created_at, updated_at) " +
                        "VALUES (?, ?, '식사', 'EQUAL', ?, 0, ?, ?, '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    trip.tripId,
                    UUID.randomUUID(),
                    amount,
                    amount,
                    currency,
                    payer,
                    payer,
                    krwAmount,
                    settlementId,
                ),
            )
        jdbc.update(
            "INSERT INTO expense_share_amount (expense_id, trip_id, trip_member_id, amount, krw_amount, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, ?, now(), now())",
            expenseId,
            trip.tripId,
            sharer,
            amount,
            krwAmount,
        )
        // 확정할 때처럼 지출과 부담액을 스냅샷으로 복사합니다.
        jdbc.update(
            "INSERT INTO settlement_expense (settlement_id, trip_id, expense_id, name, paid_date, payment_method, " +
                "payer_trip_member_id, currency, amount, exchange_rate, krw_amount, created_at, updated_at) " +
                "SELECT ?, trip_id, id, name, paid_date, payment_method, payer_trip_member_id, currency, amount, exchange_rate, " +
                "krw_amount, now(), now() FROM expense WHERE id = ?",
            settlementId,
            expenseId,
        )
        jdbc.update(
            "INSERT INTO settlement_expense_share (settlement_expense_id, trip_member_id, amount, krw_amount) " +
                "SELECT se.id, sa.trip_member_id, sa.amount, sa.krw_amount FROM settlement_expense se " +
                "JOIN expense_share_amount sa ON sa.expense_id = se.expense_id WHERE se.settlement_id = ? AND se.expense_id = ?",
            settlementId,
            expenseId,
        )
    }

    private fun insertTransfer(
        trip: TripFixture,
        settlementId: Long,
        sender: Long,
        receiver: Long,
        currency: String,
        amount: Long,
        received: Boolean,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO transfer (settlement_id, trip_id, sender_trip_member_id, receiver_trip_member_id, currency, amount, " +
                    "received_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, now(), now()) RETURNING id",
                Long::class.java,
                settlementId,
                trip.tripId,
                sender,
                receiver,
                currency,
                amount,
                if (received) Timestamp.from(RECEIVED_AT) else null,
            ),
        )

    private fun createTrip(): TripFixture {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 4, 'CONFIRMED', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    key.toString().replace("-", "").take(20),
                    key,
                ),
            )
        tripIds.add(tripId)
        val adminMemberId = createMember()
        val recorderMemberId = createMember()
        return TripFixture(
            tripId = tripId,
            adminMemberId = adminMemberId,
            adminId = addTripMember(tripId, adminMemberId, "민지", "MEMBER", role = "ADMIN"),
            recorderMemberId = recorderMemberId,
            recorderId = addTripMember(tripId, recorderMemberId, "지훈", "MEMBER"),
            guestId = addTripMember(tripId, null, "서연", "GUEST"),
        )
    }

    private fun createMember(): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, created_at, updated_at) VALUES ('GOOGLE', 'ACTIVE', now(), now()) RETURNING id",
                    Long::class.java,
                ),
            )
        memberIds.add(id)
        return id
    }

    /** [memberId]가 없으면 비로그인 참여자입니다. 나간 회원(`LEFT`)은 나간 시각을 함께 넣습니다. */
    private fun addTripMember(
        tripId: Long,
        memberId: Long?,
        tripNickname: String,
        status: String,
        role: String = "MEMBER",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, left_at, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?::trip_member_role, ?::trip_member_status, ?, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                memberId,
                tripNickname,
                role,
                status,
                if (status == "LEFT") Timestamp.from(Instant.now()) else null,
            ),
        )

    private data class TripFixture(
        val tripId: Long,
        val adminMemberId: Long,
        val adminId: Long,
        val recorderMemberId: Long,
        val recorderId: Long,
        val guestId: Long,
    )

    companion object {
        private val PUBLISHED_AT: Instant = Instant.parse("2026-11-08T01:00:00Z")
        private val RECEIVED_AT: Instant = Instant.parse("2026-11-08T02:00:00Z")
    }
}
