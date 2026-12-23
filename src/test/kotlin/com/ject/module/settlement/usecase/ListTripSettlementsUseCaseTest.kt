package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.SettlementBalance
import com.ject.module.settlement.domain.SettlementListResult
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.SettlementTotal
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

class ListTripSettlementsUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var settlementRepository: SettlementRepository

    @Autowired
    private lateinit var listTripSettlementsUseCase: ListTripSettlementsUseCase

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

        test("여행에 참여 중이 아닌 회원이 조회하면 403으로 거절한다") {
            // given
            val trip = createTrip()
            val leftMemberId = createMember()
            addTripMember(trip.tripId, leftMemberId, "도윤", "LEFT")
            val outsiderId = createMember()

            // when
            val left = shouldThrow<BusinessException> { listTripSettlementsUseCase.list(leftMemberId, trip.tripId, null, 0, 20) }
            val outsider = shouldThrow<BusinessException> { listTripSettlementsUseCase.list(outsiderId, trip.tripId, null, 0, 20) }

            // then
            assertSoftly {
                left.errorCode shouldBe CommonErrorCode.FORBIDDEN
                outsider.errorCode shouldBe CommonErrorCode.FORBIDDEN
            }
        }

        test("발행 전 준비와 삭제한 정산은 목록에서 뺀다") {
            // given
            val trip = createTrip()
            val publishedId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", at("2026-11-08T01:00:00Z"))
            includeKrwExpense(trip, publishedId, 12000)
            saveResult(
                publishedId,
                "KRW",
                total = 12000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 12000L),
                shared = mapOf(trip.recorderId to 12000L),
            )
            insertSettlement(trip, "DRAFT", null, null)
            val deletedId = insertSettlement(trip, "COMPLETED", "SINGLE_CURRENCY", at("2026-11-08T02:00:00Z"), deleted = true)
            includeKrwExpense(trip, deletedId, 12000)
            saveResult(
                deletedId,
                "KRW",
                total = 12000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 12000L),
                shared = mapOf(trip.recorderId to 12000L),
            )

            // when
            val result = listTripSettlementsUseCase.list(trip.adminMemberId, trip.tripId, null, 0, 20)

            // then
            assertSoftly {
                result.items.map { it.settlementId } shouldContainExactly listOf(publishedId)
                result.totalElements shouldBe 1
                result.hasNext shouldBe false
            }
        }

        test("상태 필터를 주면 그 상태의 발행 정산만 반환한다") {
            // given
            val trip = createTrip()
            val inProgressId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", at("2026-11-08T01:00:00Z"))
            includeKrwExpense(trip, inProgressId, 12000)
            saveResult(
                inProgressId,
                "KRW",
                total = 12000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 12000L),
                shared = mapOf(trip.recorderId to 12000L),
            )
            val completedId = insertSettlement(trip, "COMPLETED", "SINGLE_CURRENCY", at("2026-11-08T02:00:00Z"))
            includeKrwExpense(trip, completedId, 12000)
            saveResult(
                completedId,
                "KRW",
                total = 12000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 12000L),
                shared = mapOf(trip.recorderId to 12000L),
            )
            val canceledId = insertSettlement(trip, "CANCELED", "SINGLE_CURRENCY", at("2026-11-08T03:00:00Z"))
            includeKrwExpense(trip, canceledId, 12000)
            saveResult(
                canceledId,
                "KRW",
                total = 12000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 12000L),
                shared = mapOf(trip.recorderId to 12000L),
            )

            // when
            val completed = listTripSettlementsUseCase.list(trip.adminMemberId, trip.tripId, SettlementStatus.COMPLETED, 0, 20)
            val canceled = listTripSettlementsUseCase.list(trip.adminMemberId, trip.tripId, SettlementStatus.CANCELED, 0, 20)

            // then
            assertSoftly {
                completed.items.map { it.settlementId } shouldContainExactly listOf(completedId)
                completed.totalElements shouldBe 1
                canceled.items.map { it.settlementId } shouldContainExactly listOf(canceledId)
            }
        }

        test("목록은 발행 시각 내림차순, 같으면 정산 ID 내림차순이다") {
            // given
            val trip = createTrip()
            val earliestId = insertSettlement(trip, "COMPLETED", "SINGLE_CURRENCY", at("2026-11-08T01:00:00Z"))
            val sameTimeFirstId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", at("2026-11-08T03:00:00Z"))
            val sameTimeSecondId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", at("2026-11-08T03:00:00Z"))
            val middleId = insertSettlement(trip, "CANCELED", "SINGLE_CURRENCY", at("2026-11-08T02:00:00Z"))
            listOf(earliestId, sameTimeFirstId, sameTimeSecondId, middleId).forEach {
                includeKrwExpense(trip, it, 12000)
                saveResult(
                    it,
                    "KRW",
                    total = 12000,
                    expenseCount = 1,
                    paid = mapOf(trip.adminId to 12000L),
                    shared = mapOf(trip.recorderId to 12000L),
                )
            }

            // when
            val firstPage = listTripSettlementsUseCase.list(trip.adminMemberId, trip.tripId, null, 0, 3)
            val secondPage = listTripSettlementsUseCase.list(trip.adminMemberId, trip.tripId, null, 1, 3)

            // then
            assertSoftly {
                firstPage.items.map { it.settlementId } shouldContainExactly listOf(sameTimeSecondId, sameTimeFirstId, middleId)
                firstPage.hasNext shouldBe true
                secondPage.items.map { it.settlementId } shouldContainExactly listOf(earliestId)
                secondPage.totalElements shouldBe 4
                secondPage.hasNext shouldBe false
            }
        }

        test("내 송금 총액은 요청자가 송금인인 송금을 통화별로 합산하고 수령 확인한 송금도 포함한다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "BY_CURRENCY", at("2026-11-08T01:00:00Z"))
            // 원화 30,000원과 10.00달러를 다른 참여자가 결제하고 요청자(지훈)가 부담
            includeExpense(trip, settlementId, "KRW", 30000, 30000, payer = trip.adminId, sharer = trip.recorderId)
            includeExpense(trip, settlementId, "USD", 1000, 14000, payer = trip.guestId, sharer = trip.recorderId)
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
                paid = mapOf(trip.guestId to 1000L),
                shared = mapOf(trip.recorderId to 1000L),
            )
            insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = trip.adminId, "KRW", 20000, received = true)
            insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = trip.guestId, "KRW", 10000, received = false)
            insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = trip.guestId, "USD", 1000, received = false)
            // 요청자가 받는 송금은 더하지 않음
            insertTransfer(trip, settlementId, sender = trip.guestId, receiver = trip.recorderId, "KRW", 5000, received = false)

            // when
            val result = listTripSettlementsUseCase.list(trip.recorderMemberId, trip.tripId, null, 0, 20)

            // then
            val item = result.items.single()
            assertSoftly {
                item.mySendTotals shouldContainExactly
                    listOf(
                        SettlementListResult.CurrencyAmount(ExpenseCurrency.KRW, BigDecimal("30000")),
                        SettlementListResult.CurrencyAmount(ExpenseCurrency.USD, BigDecimal("10.00")),
                    )
                item.totals shouldContainExactly
                    listOf(
                        SettlementListResult.CurrencyAmount(ExpenseCurrency.KRW, BigDecimal("30000")),
                        SettlementListResult.CurrencyAmount(ExpenseCurrency.USD, BigDecimal("10.00")),
                    )
                item.expenseCount shouldBe 2
            }
        }

        test("요청자가 보낼 송금이 없으면 내 송금 총액은 빈 배열이다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", at("2026-11-08T01:00:00Z"))
            // 관리자가 원화 30,000원을 결제하고 지훈이 부담
            includeExpense(trip, settlementId, "KRW", 30000, 30000, payer = trip.adminId, sharer = trip.recorderId)
            saveResult(
                settlementId,
                "KRW",
                total = 30000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 30000L),
                shared = mapOf(trip.recorderId to 30000L),
            )
            insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = trip.adminId, "KRW", 30000, received = false)

            // when
            val result = listTripSettlementsUseCase.list(trip.adminMemberId, trip.tripId, null, 0, 20)

            // then
            assertSoftly {
                result.items
                    .single()
                    .mySendTotals
                    .shouldBeEmpty()
                result.items.single().totals shouldContainExactly
                    listOf(SettlementListResult.CurrencyAmount(ExpenseCurrency.KRW, BigDecimal("30000")))
            }
        }
    }

    private fun at(value: String): Instant = Instant.parse(value)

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

    /** 관리자가 결제하고 지훈이 부담한 원화 지출을 정산에 포함합니다. */
    private fun includeKrwExpense(
        trip: TripFixture,
        settlementId: Long,
        amount: Long,
    ) {
        includeExpense(trip, settlementId, "KRW", amount, amount, payer = trip.adminId, sharer = trip.recorderId)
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
    ) {
        jdbc.update(
            "INSERT INTO transfer (settlement_id, trip_id, sender_trip_member_id, receiver_trip_member_id, currency, amount, " +
                "received_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, now(), now())",
            settlementId,
            trip.tripId,
            sender,
            receiver,
            currency,
            amount,
            if (received) Timestamp.from(Instant.now()) else null,
        )
    }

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
}
