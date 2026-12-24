package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.settlement.domain.SettlementBalance
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatementResult
import com.ject.module.settlement.domain.SettlementTotal
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class GetSettlementStatementUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var settlementRepository: SettlementRepository

    @Autowired
    private lateinit var getSettlementStatementUseCase: GetSettlementStatementUseCase

    @Autowired
    private lateinit var getSettlementDetailUseCase: GetSettlementDetailUseCase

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

        test("비로그인 참여자의 정산서를 조회하면 잔액, 송금 관계와 결제 상세를 반환한다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            // 관리자가 원화 30,000원을 결제하고 관리자 10,000원, 서연(비로그인) 20,000원 부담
            val expenseId =
                includeExpense(
                    trip,
                    settlementId,
                    "KRW",
                    30000,
                    30000,
                    payer = trip.adminId,
                    shares = listOf(Share(trip.adminId, 10000), Share(trip.guestId, 20000)),
                    name = "저녁",
                )
            saveResult(
                settlementId,
                "KRW",
                total = 30000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 30000L),
                shared = mapOf(trip.adminId to 10000L, trip.guestId to 20000L),
            )
            val transferId =
                insertTransfer(trip, settlementId, sender = trip.guestId, receiver = trip.adminId, "KRW", 20000, received = false)

            // when
            val result = getSettlementStatementUseCase.get(trip.recorderMemberId, trip.tripId, settlementId, trip.guestId)

            // then
            assertSoftly {
                result.tripName shouldBe "도쿄 여행"
                result.tripMemberId shouldBe trip.guestId
                result.expenseCount shouldBe 1
                result.createdAt shouldBe PUBLISHED_AT
                result.totals.map { it.currency to it.amount } shouldContainExactly listOf(ExpenseCurrency.KRW to BigDecimal("30000"))
                result.participants shouldContainExactly
                    listOf(
                        SettlementStatementResult.Participant(trip.adminId, "민지", TripMemberStatus.MEMBER),
                        SettlementStatementResult.Participant(trip.guestId, "서연", TripMemberStatus.GUEST),
                    )
                result.balances shouldContainExactly
                    listOf(
                        SettlementStatementResult.Balance(
                            ExpenseCurrency.KRW,
                            paidAmount = BigDecimal("0"),
                            shareAmount = BigDecimal("20000"),
                            balance = BigDecimal("-20000"),
                        ),
                    )
                result.transfers.map { it.transferId } shouldContainExactly listOf(transferId)
                result.transfers.single().isReceivable shouldBe true
                result.expenses shouldContainExactly
                    listOf(
                        SettlementStatementResult.Expense(
                            expenseId = expenseId,
                            name = "저녁",
                            paidDate = LocalDate.parse("2026-11-05"),
                            paymentMethod = PaymentMethod.CARD,
                            currency = ExpenseCurrency.KRW,
                            exchangeRate = BigDecimal("1.000000000000"),
                            amount = BigDecimal("30000"),
                            shareAmount = BigDecimal("20000"),
                            amountKrw = BigDecimal("30000"),
                            shareAmountKrw = BigDecimal("20000"),
                            payerTripMemberId = trip.adminId,
                        ),
                    )
            }
        }

        test("확정한 뒤 지출 원본을 수정하거나 삭제해도 목록, 상세와 정산서는 같다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip, "CANCELED", "BY_CURRENCY", PUBLISHED_AT)
            val modifiedId =
                includeExpense(
                    trip,
                    settlementId,
                    "JPY",
                    3000,
                    27000,
                    payer = trip.adminId,
                    shares = listOf(Share(trip.guestId, 3000, 27000)),
                )
            val deletedId =
                includeExpense(trip, settlementId, "KRW", 8000, 8000, payer = trip.guestId, shares = listOf(Share(trip.adminId, 8000)))
            saveResult(
                settlementId,
                "JPY",
                total = 3000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 3000L),
                shared = mapOf(trip.guestId to 3000L),
            )
            saveResult(
                settlementId,
                "KRW",
                total = 8000,
                expenseCount = 1,
                paid = mapOf(trip.guestId to 8000L),
                shared = mapOf(trip.adminId to 8000L),
            )
            val query = {
                Triple(
                    listTripSettlementsUseCase.list(trip.adminMemberId, trip.tripId, null, 0, 20),
                    getSettlementDetailUseCase.get(trip.adminMemberId, trip.tripId, settlementId),
                    getSettlementStatementUseCase.get(trip.adminMemberId, trip.tripId, settlementId, trip.guestId),
                )
            }
            val before = query()

            // when
            jdbc.update(
                "UPDATE expense SET name = '수정', paid_date = '2026-11-07', payment_method = 'CASH', payer_trip_member_id = ?, " +
                    "currency = 'USD', original_amount = 1, amount = 1, exchange_rate = 2, krw_amount = 2 WHERE id = ?",
                trip.recorderId,
                modifiedId,
            )
            jdbc.update("DELETE FROM expense_share_amount WHERE expense_id = ?", modifiedId)
            jdbc.update("UPDATE expense SET deleted_at = now() WHERE id = ?", deletedId)
            val after = query()

            // then
            after shouldBe before
        }

        test("취소한 정산은 수령인이 참여 중이어도 수령을 확인할 수 없고 확인한 시각은 유지한다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip, "CANCELED", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(trip, settlementId, "KRW", 30000, 30000, payer = trip.adminId, shares = listOf(Share(trip.guestId, 30000)))
            saveResult(
                settlementId,
                "KRW",
                total = 30000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 30000L),
                shared = mapOf(trip.guestId to 30000L),
            )
            insertTransfer(trip, settlementId, sender = trip.guestId, receiver = trip.adminId, "KRW", 30000, received = true)

            // when
            val detail = getSettlementDetailUseCase.get(trip.adminMemberId, trip.tripId, settlementId)
            val statement = getSettlementStatementUseCase.get(trip.adminMemberId, trip.tripId, settlementId, trip.guestId)

            // then
            assertSoftly {
                listOf(detail.transfers.single(), statement.transfers.single()).forEach {
                    it.isReceivable shouldBe false
                    it.receivedAt shouldBe RECEIVED_AT
                }
            }
        }

        test("결제자나 부담자가 아닌 참여자의 정산서를 요청하면 404로 응답한다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(trip, settlementId, "KRW", 30000, 30000, payer = trip.adminId, shares = listOf(Share(trip.guestId, 30000)))
            saveResult(
                settlementId,
                "KRW",
                total = 30000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 30000L),
                shared = mapOf(trip.guestId to 30000L),
            )

            // when
            val notIncluded =
                shouldThrow<BusinessException> {
                    getSettlementStatementUseCase.get(trip.adminMemberId, trip.tripId, settlementId, trip.recorderId)
                }
            val notParticipant =
                shouldThrow<BusinessException> {
                    getSettlementStatementUseCase.get(trip.adminMemberId, trip.tripId, settlementId, Long.MAX_VALUE)
                }

            // then
            assertSoftly {
                notIncluded.errorCode shouldBe CommonErrorCode.NOT_FOUND
                notParticipant.errorCode shouldBe CommonErrorCode.NOT_FOUND
            }
        }

        test("탈퇴 회원의 정산서를 요청하면 404로 응답한다") {
            // given
            val trip = createTrip()
            val withdrawnId = addWithdrawnMember(trip, "하준", Instant.parse("2026-11-09T00:00:00Z"))
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(trip, settlementId, "KRW", 30000, 30000, payer = withdrawnId, shares = listOf(Share(trip.guestId, 30000)))
            saveResult(
                settlementId,
                "KRW",
                total = 30000,
                expenseCount = 1,
                paid = mapOf(withdrawnId to 30000L),
                shared = mapOf(trip.guestId to 30000L),
            )

            // when
            val exception =
                shouldThrow<BusinessException> {
                    getSettlementStatementUseCase.get(trip.adminMemberId, trip.tripId, settlementId, withdrawnId)
                }

            // then
            exception.errorCode shouldBe CommonErrorCode.NOT_FOUND
        }

        test("결제 상세는 정산의 모든 지출을 결제 날짜 오름차순, 같으면 지출 ID 순으로 담고 부담하지 않은 지출의 부담액은 0이다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            val laterDateId =
                includeExpense(
                    trip,
                    settlementId,
                    "KRW",
                    10000,
                    10000,
                    payer = trip.adminId,
                    shares = listOf(Share(trip.guestId, 10000)),
                    paidDate = "2026-11-06",
                )
            val sameDateFirstId =
                includeExpense(
                    trip,
                    settlementId,
                    "KRW",
                    20000,
                    20000,
                    payer = trip.adminId,
                    shares = listOf(Share(trip.guestId, 20000)),
                    paidDate = "2026-11-05",
                )
            // 서연이 부담하지 않은 지출
            val notSharedId =
                includeExpense(
                    trip,
                    settlementId,
                    "KRW",
                    30000,
                    30000,
                    payer = trip.adminId,
                    shares = listOf(Share(trip.recorderId, 30000)),
                    paidDate = "2026-11-05",
                )
            saveResult(
                settlementId,
                "KRW",
                total = 60000,
                expenseCount = 3,
                paid = mapOf(trip.adminId to 60000L),
                shared = mapOf(trip.guestId to 30000L, trip.recorderId to 30000L),
            )

            // when
            val result = getSettlementStatementUseCase.get(trip.adminMemberId, trip.tripId, settlementId, trip.guestId)

            // then
            assertSoftly {
                result.expenses.map { it.expenseId } shouldContainExactly listOf(sameDateFirstId, notSharedId, laterDateId)
                result.expenses.map { it.shareAmount } shouldContainExactly
                    listOf(BigDecimal("20000"), BigDecimal("0"), BigDecimal("10000"))
                result.expenses.map { it.shareAmountKrw } shouldContainExactly
                    listOf(BigDecimal("20000"), BigDecimal("0"), BigDecimal("10000"))
            }
        }

        test("결제 상세는 지출마다 결제자를 담고, 송금 상대가 아닌 결제자도 표시 이름과 함께 정산서 참여자에 담는다") {
            // given
            val trip = createTrip()
            val withdrawnId = addWithdrawnMember(trip, "하준", Instant.parse("2026-11-10T00:00:00Z"))
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            // 민지가 결제하고 서연이 부담해 서연이 민지에게 보낸다
            val adminPaidId =
                includeExpense(trip, settlementId, "KRW", 20000, 20000, payer = trip.adminId, shares = listOf(Share(trip.guestId, 20000)))
            // 지훈과 탈퇴한 하준이 결제했지만 서연과 주고받을 돈은 없다
            val recorderPaidId =
                includeExpense(
                    trip,
                    settlementId,
                    "KRW",
                    30000,
                    30000,
                    payer = trip.recorderId,
                    shares = listOf(Share(trip.recorderId, 30000)),
                )
            val withdrawnPaidId =
                includeExpense(trip, settlementId, "KRW", 10000, 10000, payer = withdrawnId, shares = listOf(Share(trip.recorderId, 10000)))
            insertTransfer(trip, settlementId, sender = trip.guestId, receiver = trip.adminId, "KRW", 20000, received = false)
            insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = withdrawnId, "KRW", 10000, received = false)
            saveResult(
                settlementId,
                "KRW",
                total = 60000,
                expenseCount = 3,
                paid = mapOf(trip.adminId to 20000L, trip.recorderId to 30000L, withdrawnId to 10000L),
                shared = mapOf(trip.guestId to 20000L, trip.recorderId to 40000L),
            )

            // when
            val result = getSettlementStatementUseCase.get(trip.adminMemberId, trip.tripId, settlementId, trip.guestId)

            // then
            assertSoftly {
                result.expenses.map { it.expenseId to it.payerTripMemberId } shouldContainExactly
                    listOf(adminPaidId to trip.adminId, recorderPaidId to trip.recorderId, withdrawnPaidId to withdrawnId)
                result.participants shouldContainExactly
                    listOf(
                        SettlementStatementResult.Participant(trip.adminId, "민지", TripMemberStatus.MEMBER),
                        SettlementStatementResult.Participant(trip.recorderId, "지훈", TripMemberStatus.MEMBER),
                        SettlementStatementResult.Participant(trip.guestId, "서연", TripMemberStatus.GUEST),
                        SettlementStatementResult.Participant(withdrawnId, "탈퇴한 사용자 1", TripMemberStatus.WITHDRAWN),
                    )
            }
        }

        test("원화 통합 정산의 잔액은 원화 금액으로, 통화별 정산의 잔액은 결제 통화별로 계산한다") {
            // given
            val trip = createTrip()
            // 관리자가 10.00달러(14,000원)를 결제하고 서연이 모두 부담
            val singleId = insertSettlement(trip, "CANCELED", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(
                trip,
                singleId,
                "USD",
                1000,
                14000,
                payer = trip.adminId,
                shares = listOf(Share(trip.guestId, 1000, 14000)),
                exchangeRate = "1400",
            )
            saveResult(
                singleId,
                "KRW",
                total = 14000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 14000L),
                shared = mapOf(trip.guestId to 14000L),
            )
            val byCurrencyId = insertSettlement(trip, "IN_PROGRESS", "BY_CURRENCY", PUBLISHED_AT)
            includeExpense(
                trip,
                byCurrencyId,
                "USD",
                1000,
                14000,
                payer = trip.adminId,
                shares = listOf(Share(trip.guestId, 1000, 14000)),
                exchangeRate = "1400",
            )
            // 같은 통화별 정산에 관리자가 5.00달러와 1,000엔을 더 결제하고 서연이 모두 부담
            val deletedId =
                includeExpense(
                    trip,
                    byCurrencyId,
                    "USD",
                    500,
                    7000,
                    payer = trip.adminId,
                    shares = listOf(Share(trip.guestId, 500, 7000)),
                    exchangeRate = "1400",
                )
            includeExpense(
                trip,
                byCurrencyId,
                "JPY",
                1000,
                9000,
                payer = trip.adminId,
                shares = listOf(Share(trip.guestId, 1000, 9000)),
                exchangeRate = "9",
            )
            saveResult(
                byCurrencyId,
                "JPY",
                total = 1000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 1000L),
                shared = mapOf(trip.guestId to 1000L),
            )
            saveResult(
                byCurrencyId,
                "USD",
                total = 1500,
                expenseCount = 2,
                paid = mapOf(trip.adminId to 1500L),
                shared = mapOf(trip.guestId to 1500L),
            )
            // 5.00달러 지출은 탈퇴한 결제자의 지출처럼 정산의 포함 지출에서 삭제
            jdbc.update(
                "DELETE FROM settlement_expense_share WHERE settlement_expense_id IN (SELECT id FROM settlement_expense WHERE expense_id = ?)",
                deletedId,
            )
            jdbc.update("DELETE FROM settlement_expense WHERE expense_id = ?", deletedId)

            // when
            val single = getSettlementStatementUseCase.get(trip.adminMemberId, trip.tripId, singleId, trip.guestId)
            val byCurrency = getSettlementStatementUseCase.get(trip.adminMemberId, trip.tripId, byCurrencyId, trip.guestId)

            // then
            assertSoftly {
                single.balances shouldContainExactly
                    listOf(
                        SettlementStatementResult.Balance(ExpenseCurrency.KRW, BigDecimal("0"), BigDecimal("14000"), BigDecimal("-14000")),
                    )
                single.totals shouldContainExactly
                    listOf(SettlementStatementResult.Total(ExpenseCurrency.KRW, BigDecimal("14000"), expenseCount = 1))
                byCurrency.totals shouldContainExactly
                    listOf(
                        SettlementStatementResult.Total(ExpenseCurrency.JPY, BigDecimal("1000"), expenseCount = 1),
                        SettlementStatementResult.Total(ExpenseCurrency.USD, BigDecimal("15.00"), expenseCount = 2),
                    )
                byCurrency.balances shouldContainExactly
                    listOf(
                        SettlementStatementResult.Balance(
                            ExpenseCurrency.JPY,
                            BigDecimal("0"),
                            BigDecimal("1000"),
                            BigDecimal("-1000"),
                        ),
                        SettlementStatementResult.Balance(
                            ExpenseCurrency.USD,
                            BigDecimal("0.00"),
                            BigDecimal("15.00"),
                            BigDecimal("-15.00"),
                        ),
                    )
                byCurrency.expenseCount shouldBe 3
                byCurrency.expenses.map { it.currency } shouldContainExactly listOf(ExpenseCurrency.USD, ExpenseCurrency.JPY)
                byCurrency.expenses.first().amount shouldBe BigDecimal("10.00")
                byCurrency.expenses.first().amountKrw shouldBe BigDecimal("14000")
                byCurrency.expenses
                    .first()
                    .exchangeRate
                    .compareTo(BigDecimal("1400")) shouldBe 0
            }
        }

        test("정산서 참여자의 표시 이름은 탈퇴 회원이면 탈퇴한 사용자 N이다") {
            // given
            val trip = createTrip()
            // 번호는 여행의 탈퇴 회원 전체를 탈퇴 시각 순으로 센다. 정산과 관계없는 탈퇴 회원이 가장 먼저 탈퇴했다.
            addWithdrawnMember(trip, "유나", Instant.parse("2026-11-09T00:00:00Z"))
            val laterWithdrawnId = addWithdrawnMember(trip, "하준", Instant.parse("2026-11-11T00:00:00Z"))
            val earlierWithdrawnId = addWithdrawnMember(trip, "서준", Instant.parse("2026-11-10T00:00:00Z"))
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(trip, settlementId, "KRW", 10000, 10000, payer = laterWithdrawnId, shares = listOf(Share(trip.guestId, 10000)))
            includeExpense(trip, settlementId, "KRW", 20000, 20000, payer = earlierWithdrawnId, shares = listOf(Share(trip.guestId, 20000)))
            insertTransfer(trip, settlementId, sender = trip.guestId, receiver = laterWithdrawnId, "KRW", 10000, received = false)
            insertTransfer(trip, settlementId, sender = trip.guestId, receiver = earlierWithdrawnId, "KRW", 20000, received = false)
            saveResult(
                settlementId,
                "KRW",
                total = 30000,
                expenseCount = 2,
                paid = mapOf(laterWithdrawnId to 10000L, earlierWithdrawnId to 20000L),
                shared = mapOf(trip.guestId to 30000L),
            )

            // when
            val result = getSettlementStatementUseCase.get(trip.adminMemberId, trip.tripId, settlementId, trip.guestId)

            // then
            assertSoftly {
                result.participants shouldContainExactly
                    listOf(
                        SettlementStatementResult.Participant(trip.guestId, "서연", TripMemberStatus.GUEST),
                        SettlementStatementResult.Participant(laterWithdrawnId, "탈퇴한 사용자 3", TripMemberStatus.WITHDRAWN),
                        SettlementStatementResult.Participant(earlierWithdrawnId, "탈퇴한 사용자 2", TripMemberStatus.WITHDRAWN),
                    )
                result.transfers.all { !it.isReceivable } shouldBe true
            }
        }

        test("정산서 참여자의 표시 이름은 나간 회원이면 먼저 나간 순서로 나간 회원 N이고, 먼저 나간 회원이 탈퇴해도 뒤에 나간 회원의 번호는 바뀌지 않는다") {
            // given
            val trip = createTrip()
            // 번호는 여행에서 나간 회원 전체를 나간 시각 순으로 센다. 가장 먼저 나간 유나는 나간 뒤 탈퇴했다.
            val laterLeftId = addTripMember(trip.tripId, createMember(), "하준", "LEFT", leftAt = Instant.parse("2026-11-11T00:00:00Z"))
            val earlierLeftId = addTripMember(trip.tripId, createMember(), "서준", "LEFT", leftAt = Instant.parse("2026-11-10T00:00:00Z"))
            val leftThenWithdrawnId =
                addWithdrawnMember(trip, "유나", Instant.parse("2026-11-12T00:00:00Z"), leftAt = Instant.parse("2026-11-09T00:00:00Z"))
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(trip, settlementId, "KRW", 10000, 10000, payer = laterLeftId, shares = listOf(Share(trip.guestId, 10000)))
            includeExpense(trip, settlementId, "KRW", 20000, 20000, payer = earlierLeftId, shares = listOf(Share(trip.guestId, 20000)))
            includeExpense(
                trip,
                settlementId,
                "KRW",
                30000,
                30000,
                payer = leftThenWithdrawnId,
                shares = listOf(Share(trip.guestId, 30000)),
            )
            insertTransfer(trip, settlementId, sender = trip.guestId, receiver = laterLeftId, "KRW", 10000, received = false)
            insertTransfer(trip, settlementId, sender = trip.guestId, receiver = earlierLeftId, "KRW", 20000, received = false)
            insertTransfer(trip, settlementId, sender = trip.guestId, receiver = leftThenWithdrawnId, "KRW", 30000, received = false)
            saveResult(
                settlementId,
                "KRW",
                total = 60000,
                expenseCount = 3,
                paid = mapOf(laterLeftId to 10000L, earlierLeftId to 20000L, leftThenWithdrawnId to 30000L),
                shared = mapOf(trip.guestId to 60000L),
            )

            // when
            val result = getSettlementStatementUseCase.get(trip.adminMemberId, trip.tripId, settlementId, trip.guestId)

            // then
            result.participants shouldContainExactly
                listOf(
                    SettlementStatementResult.Participant(trip.guestId, "서연", TripMemberStatus.GUEST),
                    SettlementStatementResult.Participant(laterLeftId, "나간 회원 3", TripMemberStatus.LEFT),
                    SettlementStatementResult.Participant(earlierLeftId, "나간 회원 2", TripMemberStatus.LEFT),
                    SettlementStatementResult.Participant(leftThenWithdrawnId, "탈퇴한 사용자 1", TripMemberStatus.WITHDRAWN),
                )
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

    /**
     * [payer]가 결제하고 [shares]가 나눠 부담한 지출을 넣고 정산에 포함합니다. 금액은 통화의 최소 단위 정수입니다.
     *
     * 원화 지출이 아니면 [Share.krwAmount]를 함께 줍니다. 환율은 지출에 저장한 값을 그대로 돌려주는지 보도록 [exchangeRate]로 넣습니다.
     */
    private fun includeExpense(
        trip: TripFixture,
        settlementId: Long,
        currency: String,
        amount: Long,
        krwAmount: Long,
        payer: Long,
        shares: List<Share>,
        name: String = "식사",
        paidDate: String = "2026-11-05",
        exchangeRate: String = "1",
    ): Long {
        val expenseId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, " +
                        "currency, paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, " +
                        "exchange_rate_source, krw_amount, settlement_id, created_at, updated_at) " +
                        "VALUES (?, ?, ?, 'EQUAL', ?, 0, ?, ?, ?::date, ?, ?, 'CARD', ?::numeric, 'MANUAL', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    trip.tripId,
                    UUID.randomUUID(),
                    name,
                    amount,
                    amount,
                    currency,
                    paidDate,
                    payer,
                    payer,
                    exchangeRate,
                    krwAmount,
                    settlementId,
                ),
            )
        shares.forEach {
            jdbc.update(
                "INSERT INTO expense_share_amount (expense_id, trip_id, trip_member_id, amount, krw_amount, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?, ?, now(), now())",
                expenseId,
                trip.tripId,
                it.tripMemberId,
                it.amount,
                it.krwAmount,
            )
        }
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
        return expenseId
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

    /** [withdrawnAt]에 탈퇴한 회원을 넣고 여행 참여자를 탈퇴 회원으로 둡니다. 나간 뒤 탈퇴한 회원이면 [leftAt]에 나간 시각을 줍니다. */
    private fun addWithdrawnMember(
        trip: TripFixture,
        tripNickname: String,
        withdrawnAt: Instant,
        leftAt: Instant? = null,
    ): Long {
        val memberId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, withdrawn_at, created_at, updated_at) " +
                        "VALUES ('GOOGLE', 'WITHDRAWN', ?, now(), now()) RETURNING id",
                    Long::class.java,
                    Timestamp.from(withdrawnAt),
                ),
            )
        memberIds.add(memberId)
        return addTripMember(trip.tripId, memberId, tripNickname, "WITHDRAWN", leftAt = leftAt)
    }

    /** [memberId]가 없으면 비로그인 참여자입니다. 나간 회원(`LEFT`)은 [leftAt]을 주지 않으면 지금을 나간 시각으로 넣습니다. */
    private fun addTripMember(
        tripId: Long,
        memberId: Long?,
        tripNickname: String,
        status: String,
        role: String = "MEMBER",
        leftAt: Instant? = if (status == "LEFT") Instant.now() else null,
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
                leftAt?.let(Timestamp::from),
            ),
        )

    /** 부담액 한 줄입니다. [krwAmount]를 주지 않으면 원화 지출이라 결제 통화 금액과 같습니다. */
    private data class Share(
        val tripMemberId: Long,
        val amount: Long,
        val krwAmount: Long = amount,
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
