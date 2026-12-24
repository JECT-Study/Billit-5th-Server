package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementPreparationResult
import com.ject.module.settlement.domain.SettlementPreviewResult
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.implement.ExpiredSettlementPreparationCleaner
import com.ject.module.settlement.implement.SettlementCalculator
import com.ject.module.trip.domain.TripRepository
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import jakarta.persistence.EntityManagerFactory
import org.hibernate.SessionFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.sql.Connection
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

class PreviewSettlementUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var previewSettlementUseCase: PreviewSettlementUseCase

    @Autowired
    private lateinit var cancelSettlementPreparationUseCase: CancelSettlementPreparationUseCase

    @Autowired
    private lateinit var extendSettlementPreparationLockUseCase: ExtendSettlementPreparationLockUseCase

    @Autowired
    private lateinit var expiredSettlementPreparationCleaner: ExpiredSettlementPreparationCleaner

    @Autowired
    private lateinit var tripRepository: TripRepository

    @Autowired
    private lateinit var settlementRepository: SettlementRepository

    @Autowired
    private lateinit var expenseRepository: ExpenseRepository

    @Autowired
    private lateinit var settlementCalculator: SettlementCalculator

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    @Autowired
    private lateinit var dataSource: DataSource

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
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

        test("원화 통합으로 미리보면 지출에 저장된 원화 금액으로 합친 총액, 비로그인 참여자와 나간 회원을 포함한 참여자별 잔액과 결제 통화별 부담액, 송금 관계를 받고, 부담하지 않은 결제자의 부담액은 비어 있다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            // 원화 30,000원: 관리자가 결제만 하고 참여자가 10,000원, 비로그인 참여자가 20,000원 부담
            val expense1Id =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "KRW",
                    amount = 30000,
                    krwAmount = 30000,
                    payerTripMemberId = trip.adminId,
                    shares = listOf(Share(trip.recorderId, 10000), Share(trip.guestId, 20000)),
                )
            // 30.00달러(42,000원): 참여자가 결제하고 참여자가 10.00달러(14,000원), 나간 회원이 20.00달러(28,000원) 부담
            val expense2Id =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "USD",
                    amount = 3000,
                    krwAmount = 42000,
                    payerTripMemberId = trip.recorderId,
                    shares = listOf(Share(trip.recorderId, 1000, 14000), Share(trip.leftId, 2000, 28000)),
                )
            // 3,000엔(27,000원): 나간 회원이 결제하고 혼자 부담
            val expense3Id =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "JPY",
                    amount = 3000,
                    krwAmount = 27000,
                    payerTripMemberId = trip.leftId,
                    shares = listOf(Share(trip.leftId, 3000, 27000)),
                )

            // when
            val preview = previewAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY)

            // then
            val krwShare = shareDetail(ExpenseCurrency.KRW, "10000", "10000")
            val usdShare = shareDetail(ExpenseCurrency.USD, "10.00", "14000")
            preview shouldBe
                SettlementPreviewResult(
                    settlementId = settlementId,
                    settlementMethod = SettlementMethod.SINGLE_CURRENCY,
                    expenseCount = 3,
                    totals = listOf(total(ExpenseCurrency.KRW, amount = "99000", expenseCount = 3, amountKrw = "99000")),
                    balances =
                        listOf(
                            balance(trip.adminId, ExpenseCurrency.KRW, "30000", "0", "30000", shareDetails = emptyList()),
                            balance(trip.recorderId, ExpenseCurrency.KRW, "42000", "24000", "18000", listOf(krwShare, usdShare)),
                            balance(
                                trip.guestId,
                                ExpenseCurrency.KRW,
                                "0",
                                "20000",
                                "-20000",
                                listOf(shareDetail(ExpenseCurrency.KRW, "20000", "20000")),
                            ),
                            balance(
                                trip.leftId,
                                ExpenseCurrency.KRW,
                                "27000",
                                "55000",
                                "-28000",
                                listOf(
                                    shareDetail(ExpenseCurrency.JPY, "3000", "27000"),
                                    shareDetail(ExpenseCurrency.USD, "20.00", "28000"),
                                ),
                            ),
                        ),
                    transfers =
                        listOf(
                            transfer(trip.leftId, trip.adminId, ExpenseCurrency.KRW, "28000"),
                            transfer(trip.guestId, trip.adminId, ExpenseCurrency.KRW, "2000"),
                            transfer(trip.guestId, trip.recorderId, ExpenseCurrency.KRW, "18000"),
                        ),
                    expenses =
                        listOf(
                            expense(
                                expense1Id,
                                ExpenseCurrency.KRW,
                                payerTripMemberId = trip.adminId,
                                share(trip.recorderId, "10000", "10000"),
                                share(trip.guestId, "20000", "20000"),
                            ),
                            expense(
                                expense2Id,
                                ExpenseCurrency.USD,
                                payerTripMemberId = trip.recorderId,
                                share(trip.recorderId, "10.00", "14000"),
                                share(trip.leftId, "20.00", "28000"),
                            ),
                            expense(expense3Id, ExpenseCurrency.JPY, payerTripMemberId = trip.leftId, share(trip.leftId, "3000", "27000")),
                        ),
                )
        }

        test("원화 통합으로 미리보면 부담액이 0인 결제 통화는 결제 통화별 부담액에서 빠지고, 부담액이 모두 0인 참여자와 결제액이 0인 지출도 잔액과 지출 건수에 남는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            // 원화 30,000원: 관리자가 결제하고 관리자, 참여자, 비로그인 참여자가 10,000원씩 부담
            val expense1Id =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "KRW",
                    amount = 30000,
                    krwAmount = 30000,
                    payerTripMemberId = trip.adminId,
                    shares = listOf(Share(trip.adminId, 10000), Share(trip.recorderId, 10000), Share(trip.guestId, 10000)),
                )
            // 3,000엔(27,000원): 참여자가 결제하고 관리자와 참여자가 1,500엔(13,500원)씩, 비로그인 참여자는 0엔 부담
            val expense2Id =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "JPY",
                    amount = 3000,
                    krwAmount = 27000,
                    payerTripMemberId = trip.recorderId,
                    shares = listOf(Share(trip.adminId, 1500, 13500), Share(trip.recorderId, 1500, 13500), Share(trip.guestId, 0, 0)),
                )
            // 전액 할인으로 0.00달러: 나간 회원이 결제하고 비로그인 참여자와 나간 회원의 부담액이 0.00달러
            val expense3Id =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "USD",
                    amount = 0,
                    krwAmount = 0,
                    payerTripMemberId = trip.leftId,
                    shares = listOf(Share(trip.guestId, 0, 0), Share(trip.leftId, 0, 0)),
                )

            // when
            val preview = previewAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY)

            // then
            val krwShare = shareDetail(ExpenseCurrency.KRW, "10000", "10000")
            val jpyShare = shareDetail(ExpenseCurrency.JPY, "1500", "13500")
            preview shouldBe
                SettlementPreviewResult(
                    settlementId = settlementId,
                    settlementMethod = SettlementMethod.SINGLE_CURRENCY,
                    expenseCount = 3,
                    totals = listOf(total(ExpenseCurrency.KRW, amount = "57000", expenseCount = 3, amountKrw = "57000")),
                    balances =
                        listOf(
                            balance(trip.adminId, ExpenseCurrency.KRW, "30000", "23500", "6500", listOf(krwShare, jpyShare)),
                            balance(trip.recorderId, ExpenseCurrency.KRW, "27000", "23500", "3500", listOf(krwShare, jpyShare)),
                            balance(trip.guestId, ExpenseCurrency.KRW, "0", "10000", "-10000", listOf(krwShare)),
                            balance(trip.leftId, ExpenseCurrency.KRW, "0", "0", "0", shareDetails = emptyList()),
                        ),
                    transfers =
                        listOf(
                            transfer(trip.guestId, trip.adminId, ExpenseCurrency.KRW, "6500"),
                            transfer(trip.guestId, trip.recorderId, ExpenseCurrency.KRW, "3500"),
                        ),
                    expenses =
                        listOf(
                            expense(
                                expense1Id,
                                ExpenseCurrency.KRW,
                                payerTripMemberId = trip.adminId,
                                share(trip.adminId, "10000", "10000"),
                                share(trip.recorderId, "10000", "10000"),
                                share(trip.guestId, "10000", "10000"),
                            ),
                            expense(
                                expense2Id,
                                ExpenseCurrency.JPY,
                                payerTripMemberId = trip.recorderId,
                                share(trip.adminId, "1500", "13500"),
                                share(trip.recorderId, "1500", "13500"),
                                share(trip.guestId, "0", "0"),
                            ),
                            expense(
                                expense3Id,
                                ExpenseCurrency.USD,
                                payerTripMemberId = trip.leftId,
                                share(trip.guestId, "0.00", "0"),
                                share(trip.leftId, "0.00", "0"),
                            ),
                        ),
                )
        }

        test("통화별로 미리보면 결제 통화마다 따로 계산한 총액, 잔액과 송금 관계를 받고, 잔액이 0인 참여자도 받으며 결제 통화별 부담액은 받지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            // 원화 30,000원: 관리자가 결제하고 관리자, 참여자, 비로그인 참여자가 10,000원씩 부담
            val expense1Id =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "KRW",
                    amount = 30000,
                    krwAmount = 30000,
                    payerTripMemberId = trip.adminId,
                    shares = listOf(Share(trip.adminId, 10000), Share(trip.recorderId, 10000), Share(trip.guestId, 10000)),
                )
            // 30.00달러(42,000원): 참여자가 결제하고 관리자, 참여자, 나간 회원이 10.00달러(14,000원)씩 부담
            val expense2Id =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "USD",
                    amount = 3000,
                    krwAmount = 42000,
                    payerTripMemberId = trip.recorderId,
                    shares = listOf(Share(trip.adminId, 1000, 14000), Share(trip.recorderId, 1000, 14000), Share(trip.leftId, 1000, 14000)),
                )
            // 3,000엔(27,000원): 나간 회원이 결제하고 혼자 부담해 엔화 잔액이 0
            val expense3Id =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "JPY",
                    amount = 3000,
                    krwAmount = 27000,
                    payerTripMemberId = trip.leftId,
                    shares = listOf(Share(trip.leftId, 3000, 27000)),
                )

            // when
            val preview = previewAsAdmin(trip, settlementId, token, SettlementMethod.BY_CURRENCY)

            // then
            preview shouldBe
                SettlementPreviewResult(
                    settlementId = settlementId,
                    settlementMethod = SettlementMethod.BY_CURRENCY,
                    expenseCount = 3,
                    totals =
                        listOf(
                            total(ExpenseCurrency.KRW, amount = "30000", expenseCount = 1, amountKrw = "30000"),
                            total(ExpenseCurrency.JPY, amount = "3000", expenseCount = 1, amountKrw = "27000"),
                            total(ExpenseCurrency.USD, amount = "30.00", expenseCount = 1, amountKrw = "42000"),
                        ),
                    balances =
                        listOf(
                            balance(trip.adminId, ExpenseCurrency.KRW, "30000", "10000", "20000", shareDetails = emptyList()),
                            balance(trip.adminId, ExpenseCurrency.USD, "0.00", "10.00", "-10.00", shareDetails = emptyList()),
                            balance(trip.recorderId, ExpenseCurrency.KRW, "0", "10000", "-10000", shareDetails = emptyList()),
                            balance(trip.recorderId, ExpenseCurrency.USD, "30.00", "10.00", "20.00", shareDetails = emptyList()),
                            balance(trip.guestId, ExpenseCurrency.KRW, "0", "10000", "-10000", shareDetails = emptyList()),
                            balance(trip.leftId, ExpenseCurrency.JPY, "3000", "3000", "0", shareDetails = emptyList()),
                            balance(trip.leftId, ExpenseCurrency.USD, "0.00", "10.00", "-10.00", shareDetails = emptyList()),
                        ),
                    transfers =
                        listOf(
                            transfer(trip.recorderId, trip.adminId, ExpenseCurrency.KRW, "10000"),
                            transfer(trip.guestId, trip.adminId, ExpenseCurrency.KRW, "10000"),
                            transfer(trip.adminId, trip.recorderId, ExpenseCurrency.USD, "10.00"),
                            transfer(trip.leftId, trip.recorderId, ExpenseCurrency.USD, "10.00"),
                        ),
                    expenses =
                        listOf(
                            expense(
                                expense1Id,
                                ExpenseCurrency.KRW,
                                payerTripMemberId = trip.adminId,
                                share(trip.adminId, "10000", "10000"),
                                share(trip.recorderId, "10000", "10000"),
                                share(trip.guestId, "10000", "10000"),
                            ),
                            expense(
                                expense2Id,
                                ExpenseCurrency.USD,
                                payerTripMemberId = trip.recorderId,
                                share(trip.adminId, "10.00", "14000"),
                                share(trip.recorderId, "10.00", "14000"),
                                share(trip.leftId, "10.00", "14000"),
                            ),
                            expense(expense3Id, ExpenseCurrency.JPY, payerTripMemberId = trip.leftId, share(trip.leftId, "3000", "27000")),
                        ),
                )
        }

        test("미리보면 대상 지출의 이름, 결제 날짜, 결제자와 부담액을 결제 날짜 오름차순, 같으면 지출 ID 순으로 받고, 정산 방식을 바꿔도 같은 지출 내역을 받는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            val laterDateId =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "KRW",
                    amount = 10000,
                    krwAmount = 10000,
                    payerTripMemberId = trip.adminId,
                    shares = listOf(Share(trip.guestId, 10000)),
                    name = "저녁",
                    paidDate = "2026-11-06",
                )
            val sameDateFirstId =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "USD",
                    amount = 1000,
                    krwAmount = 14000,
                    payerTripMemberId = trip.recorderId,
                    shares = listOf(Share(trip.guestId, 1000, 14000)),
                    name = "택시",
                    paidDate = "2026-11-05",
                )
            val sameDateSecondId =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "KRW",
                    amount = 20000,
                    krwAmount = 20000,
                    payerTripMemberId = trip.adminId,
                    shares = listOf(Share(trip.recorderId, 20000)),
                    name = "점심",
                    paidDate = "2026-11-05",
                )

            // when
            val krwUnified = previewAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY)
            val byCurrency = previewAsAdmin(trip, settlementId, token, SettlementMethod.BY_CURRENCY)

            // then
            val expected =
                listOf(
                    SettlementPreviewResult.Expense(
                        expenseId = sameDateFirstId,
                        name = "택시",
                        paidDate = LocalDate.parse("2026-11-05"),
                        currency = ExpenseCurrency.USD,
                        payerTripMemberId = trip.recorderId,
                        shares = listOf(share(trip.guestId, "10.00", "14000")),
                    ),
                    SettlementPreviewResult.Expense(
                        expenseId = sameDateSecondId,
                        name = "점심",
                        paidDate = LocalDate.parse("2026-11-05"),
                        currency = ExpenseCurrency.KRW,
                        payerTripMemberId = trip.adminId,
                        shares = listOf(share(trip.recorderId, "20000", "20000")),
                    ),
                    SettlementPreviewResult.Expense(
                        expenseId = laterDateId,
                        name = "저녁",
                        paidDate = LocalDate.parse("2026-11-06"),
                        currency = ExpenseCurrency.KRW,
                        payerTripMemberId = trip.adminId,
                        shares = listOf(share(trip.guestId, "10000", "10000")),
                    ),
                )
            assertSoftly {
                krwUnified.expenses shouldBe expected
                byCurrency.expenses shouldBe expected
            }
        }

        test("모든 참여자의 잔액이 0이면 어느 정산 방식이든 잔액은 받고 송금 관계는 비어 있다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            // 5.00달러(7,000원): 관리자가 결제하고 혼자 부담
            insertExpense(
                trip.tripId,
                settlementId,
                currency = "USD",
                amount = 500,
                krwAmount = 7000,
                payerTripMemberId = trip.adminId,
                shares = listOf(Share(trip.adminId, 500, 7000)),
            )

            // when
            val krwUnified = previewAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY)
            val byCurrency = previewAsAdmin(trip, settlementId, token, SettlementMethod.BY_CURRENCY)

            // then
            assertSoftly {
                krwUnified.balances shouldBe
                    listOf(
                        balance(
                            trip.adminId,
                            ExpenseCurrency.KRW,
                            "7000",
                            "7000",
                            "0",
                            listOf(shareDetail(ExpenseCurrency.USD, "5.00", "7000")),
                        ),
                    )
                krwUnified.transfers shouldBe emptyList()
                byCurrency.balances shouldBe
                    listOf(balance(trip.adminId, ExpenseCurrency.USD, "5.00", "5.00", "0.00", shareDetails = emptyList()))
                byCurrency.transfers shouldBe emptyList()
            }
        }

        test("미리보면 고른 정산 방식과 정산 통화, 수정 시각을 저장하고, 다른 방식으로 다시 미리보면 새 방식으로 바꾼다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            insertSharedKrwExpense(trip, settlementId)
            val before = Instant.now().minusMillis(1)

            // when
            previewAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY)
            val afterKrwUnified = findSettlement(settlementId)
            previewAsAdmin(trip, settlementId, token, SettlementMethod.BY_CURRENCY)
            val afterByCurrency = findSettlement(settlementId)

            // then
            assertSoftly {
                afterKrwUnified["settlement_method"] shouldBe "SINGLE_CURRENCY"
                afterKrwUnified["settlement_currency"] shouldBe "KRW"
                (afterKrwUnified["updated_at"] as Timestamp).toInstant() shouldBeGreaterThan before
                afterByCurrency["settlement_method"] shouldBe "BY_CURRENCY"
                afterByCurrency["settlement_currency"] shouldBe null
                (afterByCurrency["updated_at"] as Timestamp).toInstant() shouldBeGreaterThan
                    (afterKrwUnified["updated_at"] as Timestamp).toInstant()
            }
        }

        test("같은 방식으로 다시 미리보면 같은 결과를 받고 정산을 다시 저장하지 않아 수정 시각이 그대로다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            insertSharedKrwExpense(trip, settlementId)
            val first = previewAsAdmin(trip, settlementId, token, SettlementMethod.BY_CURRENCY)
            val afterFirst = findSettlement(settlementId)

            // when
            val second = previewAsAdmin(trip, settlementId, token, SettlementMethod.BY_CURRENCY)

            // then
            assertSoftly {
                second shouldBe first
                findSettlement(settlementId) shouldBe afterFirst
            }
        }

        test("미리보기는 포함 지출 연결과 송금 관계를 저장하지 않고 정산을 발행하지 않으며, 지출 점유와 만료 시각을 그대로 둔다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val expiresAt = Instant.now().plusSeconds(180).truncatedTo(ChronoUnit.SECONDS)
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, expiresAt)
            val expenseId = insertSharedKrwExpense(trip, settlementId)

            // when
            val preview = previewAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY)

            // then
            val settlement = findSettlement(settlementId)
            assertSoftly {
                preview.transfers shouldBe listOf(transfer(trip.recorderId, trip.adminId, ExpenseCurrency.KRW, "6000"))
                count("settlement_expense", trip.tripId) shouldBe 0
                count("transfer", trip.tripId) shouldBe 0
                settlement["status"] shouldBe "DRAFT"
                settlement["created_at"] shouldBe null
                settlement["deleted_at"] shouldBe null
                settlement["preparation_lock_expires_at"] shouldBe Timestamp.from(expiresAt)
                findExpenseSettlementId(expenseId) shouldBe settlementId
            }
        }

        test("만료됐거나 삭제됐거나 준비 중(DRAFT)이 아니거나 토큰이 다르거나 요청한 관리자가 시작한 준비가 아니면 409로 거절하고 정산 방식을 저장하지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val cases =
                mapOf(
                    "만료됨" to insertSettlement(trip.tripId, trip.adminId, token, Instant.now().minusSeconds(1)),
                    "삭제됨" to insertSettlement(trip.tripId, trip.adminId, token, valid, deleted = true),
                    "발행됨" to insertSettlement(trip.tripId, trip.adminId, token, valid, status = "IN_PROGRESS"),
                    "정산 완료" to insertSettlement(trip.tripId, trip.adminId, token, valid, status = "COMPLETED"),
                    "발행 뒤 취소" to insertSettlement(trip.tripId, trip.adminId, token, valid, status = "CANCELED"),
                    "토큰이 다름" to insertSettlement(trip.tripId, trip.adminId, UUID.randomUUID(), valid),
                    "관리자를 넘기기 전 다른 참여자가 시작함" to insertSettlement(trip.tripId, trip.recorderId, token, valid),
                )
            cases.values.forEach { insertSharedKrwExpense(trip, it) }
            val before = cases.mapValues { (_, id) -> findSettlement(id) }

            // when
            val failures =
                cases.mapValues { (_, settlementId) ->
                    shouldThrow<BusinessException> { previewAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) }.errorCode
                }

            // then
            assertSoftly {
                failures shouldBe cases.mapValues { SettlementErrorCode.PREPARATION_INVALID }
                cases.mapValues { (_, id) -> findSettlement(id) } shouldBe before
            }
        }

        test("만료 시각 직전까지는 미리보고, 만료 시각과 같은 순간부터는 409로 거절하고 정산 방식을 저장하지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val expiresAt = Instant.parse("2026-11-05T03:15:00Z")
            val beforeExpiryId = insertSettlement(trip.tripId, trip.adminId, token, expiresAt)
            val expiredNows = mapOf("같은 순간" to expiresAt, "직후" to expiresAt.plusNanos(1000))
            val expiredIds = expiredNows.mapValues { insertSettlement(trip.tripId, trip.adminId, token, expiresAt) }
            (expiredIds.values + beforeExpiryId).forEach { insertSharedKrwExpense(trip, it) }

            // when
            previewAt(expiresAt.minusNanos(1000), trip, beforeExpiryId, token)
            val errorCodes =
                expiredNows.mapValues { (moment, now) ->
                    shouldThrow<BusinessException> { previewAt(now, trip, expiredIds.getValue(moment), token) }.errorCode
                }

            // then
            assertSoftly {
                findSettlement(beforeExpiryId)["settlement_method"] shouldBe "SINGLE_CURRENCY"
                errorCodes shouldBe expiredNows.mapValues { SettlementErrorCode.PREPARATION_INVALID }
                expiredIds.mapValues { (_, id) -> findSettlement(id)["settlement_method"] } shouldBe expiredNows.mapValues { null }
            }
        }

        test("여행이 없거나 삭제됐거나 정산이 없거나 다른 여행의 정산이면 404, 관리자가 아니면 정산이 없어도 403으로 거절하고 정산 방식을 저장하지 않는다") {
            // given
            val trip = createTrip()
            val otherTrip = createTrip()
            val deletedTrip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, valid)
            val otherTripSettlementId = insertSettlement(otherTrip.tripId, otherTrip.adminId, token, valid)
            val deletedTripSettlementId = insertSettlement(deletedTrip.tripId, deletedTrip.adminId, token, valid)
            insertSharedKrwExpense(trip, settlementId)
            insertSharedKrwExpense(otherTrip, otherTripSettlementId)
            insertSharedKrwExpense(deletedTrip, deletedTripSettlementId)
            jdbc.update("UPDATE trip SET deleted_at = now() WHERE id = ?", deletedTrip.tripId)
            val settlementIds = listOf(settlementId, otherTripSettlementId, deletedTripSettlementId)
            val before = settlementIds.map { findSettlement(it) }

            // when
            val failures =
                mapOf(
                    "없는 여행" to Triple(trip.adminMemberId, Long.MAX_VALUE, settlementId),
                    "삭제된 여행" to Triple(deletedTrip.adminMemberId, deletedTrip.tripId, deletedTripSettlementId),
                    "없는 정산" to Triple(trip.adminMemberId, trip.tripId, Long.MAX_VALUE),
                    "다른 여행의 정산" to Triple(trip.adminMemberId, trip.tripId, otherTripSettlementId),
                    "관리자가 아닌 참여자" to Triple(trip.recorderMemberId, trip.tripId, settlementId),
                    "관리자가 아닌 참여자가 보낸 없는 정산" to Triple(trip.recorderMemberId, trip.tripId, Long.MAX_VALUE),
                ).mapValues { (_, request) ->
                    shouldThrow<BusinessException> {
                        previewSettlementUseCase.preview(
                            request.first,
                            request.second,
                            request.third,
                            token,
                            SettlementMethod.SINGLE_CURRENCY,
                        )
                    }.errorCode
                }

            // then
            assertSoftly {
                failures shouldBe
                    mapOf(
                        "없는 여행" to CommonErrorCode.NOT_FOUND,
                        "삭제된 여행" to CommonErrorCode.NOT_FOUND,
                        "없는 정산" to CommonErrorCode.NOT_FOUND,
                        "다른 여행의 정산" to CommonErrorCode.NOT_FOUND,
                        "관리자가 아닌 참여자" to CommonErrorCode.FORBIDDEN,
                        "관리자가 아닌 참여자가 보낸 없는 정산" to CommonErrorCode.FORBIDDEN,
                    )
                settlementIds.map { findSettlement(it) } shouldBe before
            }
        }

        test("부담액 합계가 결제액과 다른 지출이 있어 계산할 수 없으면 예외를 던지고 정산 방식을 저장하지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            // 결제액은 12,000원인데 부담액은 6,000원만 저장된 지출
            insertExpense(
                trip.tripId,
                settlementId,
                currency = "KRW",
                amount = 12000,
                krwAmount = 12000,
                payerTripMemberId = trip.adminId,
                shares = listOf(Share(trip.recorderId, 6000)),
            )
            val before = findSettlement(settlementId)

            // when
            shouldThrow<IllegalArgumentException> { previewAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) }

            // then
            findSettlement(settlementId) shouldBe before
        }

        test("취소가 먼저 정산 행을 잠그면 미리보기는 취소가 끝난 뒤 409로 거절하고 정산 방식을 저장하지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            val expenseId = insertSharedKrwExpense(trip, settlementId)

            // when
            val (cancel, preview) =
                inLockQueueOrder(
                    settlementId,
                    { cancelSettlementPreparationUseCase.cancel(trip.adminMemberId, trip.tripId, settlementId, token) },
                    { previewAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) },
                )

            // then
            val settlement = findSettlement(settlementId)
            assertSoftly {
                cancel.isSuccess shouldBe true
                (preview.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                settlement["settlement_method"] shouldBe null
                (settlement["deleted_at"] != null) shouldBe true
                findExpenseSettlementId(expenseId) shouldBe null
            }
        }

        test("미리보기가 먼저 정산 행을 잠그면 점유가 풀리기 전의 지출로 계산한 결과를 받고, 취소는 미리보기가 끝난 뒤 준비를 취소한다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            val expenseId = insertSharedKrwExpense(trip, settlementId)

            // when
            val (preview, cancel) =
                inLockQueueOrder(
                    settlementId,
                    { previewAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) },
                    { cancelSettlementPreparationUseCase.cancel(trip.adminMemberId, trip.tripId, settlementId, token) },
                )

            // then
            val settlement = findSettlement(settlementId)
            assertSoftly {
                (preview.getOrThrow() as SettlementPreviewResult).expenseCount shouldBe 1
                cancel.isSuccess shouldBe true
                settlement["settlement_method"] shouldBe "SINGLE_CURRENCY"
                (settlement["deleted_at"] != null) shouldBe true
                findExpenseSettlementId(expenseId) shouldBe null
            }
        }

        test("만료 정리가 먼저 정산 행을 잠가 만료된 준비를 정리하면 미리보기는 정리가 끝난 뒤 409로 거절하고 정산 방식을 저장하지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            val expenseId = insertSharedKrwExpense(trip, settlementId)

            // when
            val (cleanedUp, preview) =
                inLockQueueOrder(
                    settlementId,
                    { expiredSettlementPreparationCleaner.cleanUp(trip.tripId, settlementId) },
                    { previewAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) },
                    beforeCommit = { expirePreparation(it, settlementId) },
                )

            // then
            val settlement = findSettlement(settlementId)
            assertSoftly {
                cleanedUp.getOrThrow() shouldBe true
                (preview.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                settlement["settlement_method"] shouldBe null
                (settlement["deleted_at"] != null) shouldBe true
                findExpenseSettlementId(expenseId) shouldBe null
            }
        }

        test("정산 행 잠금을 기다리는 동안 만료 시각이 지나면 미리보기는 409로 거절하고 정산 방식을 저장하지 않으며, 뒤따른 만료 정리가 지출 점유를 푼다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            val expenseId = insertSharedKrwExpense(trip, settlementId)

            // when
            val (preview, cleanedUp) =
                inLockQueueOrder(
                    settlementId,
                    { previewAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) },
                    { expiredSettlementPreparationCleaner.cleanUp(trip.tripId, settlementId) },
                    beforeCommit = { expirePreparation(it, settlementId) },
                )

            // then
            val settlement = findSettlement(settlementId)
            assertSoftly {
                (preview.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                cleanedUp.getOrThrow() shouldBe true
                settlement["settlement_method"] shouldBe null
                (settlement["deleted_at"] != null) shouldBe true
                findExpenseSettlementId(expenseId) shouldBe null
            }
        }

        test("연장과 미리보기가 같은 정산 행을 두고 겹치면 어느 순서든 늦춘 만료 시각과 정산 방식이 모두 남는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val orders = listOf("연장이 먼저", "미리보기가 먼저")
            val settlementIds = orders.associateWith { insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180)) }
            settlementIds.values.forEach { insertSharedKrwExpense(trip, it) }

            // when
            val extendedExpiresAt =
                settlementIds.mapValues { (order, settlementId) ->
                    val extend = { extendSettlementPreparationLockUseCase.extend(trip.adminMemberId, trip.tripId, settlementId, token) }
                    val preview = { previewAsAdmin(trip, settlementId, token, SettlementMethod.BY_CURRENCY) }
                    val (extended, previewed) =
                        if (order == "연장이 먼저") {
                            inLockQueueOrder(settlementId, extend, preview)
                        } else {
                            inLockQueueOrder(settlementId, preview, extend).let { it.second to it.first }
                        }
                    previewed.getOrThrow()
                    extended.getOrThrow() as Instant
                }

            // then
            assertSoftly {
                settlementIds.mapValues { (_, id) -> findSettlement(id)["settlement_method"] } shouldBe
                    orders.associateWith { "BY_CURRENCY" }
                settlementIds.mapValues { (_, id) -> findSettlement(id)["preparation_lock_expires_at"] } shouldBe
                    extendedExpiresAt.mapValues { (_, expiresAt) -> Timestamp.from(expiresAt) }
                extendedExpiresAt.values.forEach {
                    it shouldBeGreaterThan Instant.now().plus(SettlementPreparationResult.DURATION).minusSeconds(60)
                }
            }
        }

        test("대상 지출이 512건이어도 3건일 때와 같은 횟수의 SQL로 미리본다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val fewId = insertSettlement(trip.tripId, trip.adminId, token, valid)
            val manyId = insertSettlement(trip.tripId, trip.adminId, token, valid)
            // 지출마다 원화 1,000원: 관리자가 결제하고 관리자와 참여자가 500원씩 부담
            insertSharedKrwExpenses(trip, fewId, count = 3)
            insertSharedKrwExpenses(trip, manyId, count = 512)
            val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
            statistics.isStatisticsEnabled = true

            // when
            val (fewStatements, manyStatements, many) =
                try {
                    statistics.clear()
                    previewAsAdmin(trip, fewId, token, SettlementMethod.SINGLE_CURRENCY)
                    val fewStatements = statistics.prepareStatementCount
                    statistics.clear()
                    val many = previewAsAdmin(trip, manyId, token, SettlementMethod.SINGLE_CURRENCY)
                    Triple(fewStatements, statistics.prepareStatementCount, many)
                } finally {
                    statistics.isStatisticsEnabled = false
                }

            // then
            assertSoftly {
                fewStatements shouldBeGreaterThan 0L
                manyStatements shouldBe fewStatements
                many.expenseCount shouldBe 512
                many.totals shouldBe listOf(total(ExpenseCurrency.KRW, amount = "512000", expenseCount = 512, amountKrw = "512000"))
                many.transfers shouldBe listOf(transfer(trip.recorderId, trip.adminId, ExpenseCurrency.KRW, "256000"))
            }
        }
    }

    /** 관리자가 [token]으로 [settlementId]의 정산 준비를 [settlementMethod]로 미리봅니다. */
    private fun previewAsAdmin(
        trip: TripFixture,
        settlementId: Long,
        token: UUID,
        settlementMethod: SettlementMethod,
    ): SettlementPreviewResult = previewSettlementUseCase.preview(trip.adminMemberId, trip.tripId, settlementId, token, settlementMethod)

    /** 서버 시각을 [now]로 고정하고 관리자가 [token]으로 [settlementId]의 정산 준비를 원화 통합으로 미리봅니다. */
    private fun previewAt(
        now: Instant,
        trip: TripFixture,
        settlementId: Long,
        token: UUID,
    ) {
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val useCase = PreviewSettlementUseCase(tripRepository, settlementRepository, expenseRepository, settlementCalculator, clock)
        transactionTemplate.execute {
            useCase.preview(trip.adminMemberId, trip.tripId, settlementId, token, SettlementMethod.SINGLE_CURRENCY)
        }
    }

    private fun total(
        currency: ExpenseCurrency,
        amount: String,
        expenseCount: Int,
        amountKrw: String,
    ) = SettlementPreviewResult.Total(currency, BigDecimal(amount), expenseCount, BigDecimal(amountKrw))

    private fun balance(
        tripMemberId: Long,
        currency: ExpenseCurrency,
        paidAmount: String,
        shareAmount: String,
        balance: String,
        shareDetails: List<SettlementPreviewResult.ShareDetail>,
    ) = SettlementPreviewResult.Balance(
        tripMemberId = tripMemberId,
        currency = currency,
        paidAmount = BigDecimal(paidAmount),
        shareAmount = BigDecimal(shareAmount),
        balance = BigDecimal(balance),
        shareDetails = shareDetails,
    )

    private fun shareDetail(
        currency: ExpenseCurrency,
        shareAmount: String,
        shareAmountKrw: String,
    ) = SettlementPreviewResult.ShareDetail(currency, BigDecimal(shareAmount), BigDecimal(shareAmountKrw))

    /** [insertExpense]의 기본 이름과 결제 날짜로 넣은 지출입니다. */
    private fun expense(
        expenseId: Long,
        currency: ExpenseCurrency,
        payerTripMemberId: Long,
        vararg shares: SettlementPreviewResult.Share,
    ) = SettlementPreviewResult.Expense(
        expenseId = expenseId,
        name = "식사",
        paidDate = LocalDate.parse("2026-11-05"),
        currency = currency,
        payerTripMemberId = payerTripMemberId,
        shares = shares.toList(),
    )

    private fun share(
        tripMemberId: Long,
        shareAmount: String,
        shareAmountKrw: String,
    ) = SettlementPreviewResult.Share(tripMemberId, BigDecimal(shareAmount), BigDecimal(shareAmountKrw))

    private fun transfer(
        senderTripMemberId: Long,
        receiverTripMemberId: Long,
        currency: ExpenseCurrency,
        amount: String,
    ) = SettlementPreviewResult.Transfer(senderTripMemberId, receiverTripMemberId, currency, BigDecimal(amount))

    /**
     * 다른 트랜잭션에서 [settlementId] 행을 잠근 채 [first]가 그 잠금을 기다리게 한 뒤 [second]도 기다리게 하고, [beforeCommit]을 실행한 다음 커밋합니다.
     * PostgreSQL은 같은 행을 기다린 순서대로 잠금을 넘기므로 [first]가 먼저 끝난 뒤 [second]가 실행됩니다.
     */
    private fun inLockQueueOrder(
        settlementId: Long,
        first: () -> Any,
        second: () -> Any,
        beforeCommit: (Connection) -> Unit = {},
    ): Pair<Result<Any>, Result<Any>> {
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                dataSource.connection.use { connection ->
                    connection.autoCommit = false
                    connection.createStatement().use { it.execute("SELECT id FROM settlement WHERE id = $settlementId FOR UPDATE") }
                    val firstFuture = executor.submit(Callable { first() })
                    awaitLockWaiters(connection)
                    val secondFuture = executor.submit(Callable { second() })
                    awaitLockWaiters(connection, waiters = 2)
                    beforeCommit(connection)
                    connection.commit()
                    firstFuture to secondFuture
                }
            return outcome(futures.first) to outcome(futures.second)
        } finally {
            executor.shutdownNow()
        }
    }

    /** 정산 행을 잠근 [connection]에서 만료 시각을 지금으로 바꿔, 기다리던 요청이 잠금을 얻은 뒤에는 준비가 만료돼 있게 합니다. */
    private fun expirePreparation(
        connection: Connection,
        settlementId: Long,
    ) {
        connection.prepareStatement("UPDATE settlement SET preparation_lock_expires_at = ? WHERE id = ?").use {
            it.setTimestamp(1, Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS)))
            it.setLong(2, settlementId)
            it.executeUpdate()
        }
    }

    private fun outcome(future: Future<Any>): Result<Any> =
        try {
            Result.success(future.get(20, TimeUnit.SECONDS))
        } catch (exception: ExecutionException) {
            Result.failure(exception.cause ?: exception)
        }

    private fun findSettlement(settlementId: Long): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT settlement_method::text AS settlement_method, settlement_currency, status::text AS status, " +
                "preparation_lock_expires_at, deleted_at, created_at, updated_at FROM settlement WHERE id = ?",
            settlementId,
        )

    private fun findExpenseSettlementId(expenseId: Long): Long? =
        jdbc.queryForObject("SELECT settlement_id FROM expense WHERE id = ?", Long::class.java, expenseId)

    private fun count(
        table: String,
        tripId: Long,
    ): Int = checkNotNull(jdbc.queryForObject("SELECT count(*) FROM $table WHERE trip_id = ?", Int::class.java, tripId))

    /** 수정 시각은 1시간 전으로 둡니다. */
    private fun insertSettlement(
        tripId: Long,
        ownerTripMemberId: Long,
        token: UUID,
        expiresAt: Instant,
        deleted: Boolean = false,
        status: String = "DRAFT",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, status, preparation_lock_owner_trip_member_id, preparation_lock_token, " +
                    "preparation_lock_expires_at, deleted_at, updated_at) " +
                    "VALUES (?, ?::settlement_status, ?, ?, ?, ?, now() - interval '1 hour') RETURNING id",
                Long::class.java,
                tripId,
                status,
                ownerTripMemberId,
                token,
                Timestamp.from(expiresAt),
                if (deleted) Timestamp.from(Instant.now().minusSeconds(60)) else null,
            ),
        )

    /** 원화 12,000원을 관리자가 결제하고 관리자와 참여자가 6,000원씩 부담한 지출을 [settlementId]가 점유하게 넣습니다. */
    private fun insertSharedKrwExpense(
        trip: TripFixture,
        settlementId: Long,
    ): Long =
        insertExpense(
            trip.tripId,
            settlementId,
            currency = "KRW",
            amount = 12000,
            krwAmount = 12000,
            payerTripMemberId = trip.adminId,
            shares = listOf(Share(trip.adminId, 6000), Share(trip.recorderId, 6000)),
        )

    /**
     * [settlementId]가 점유한 지출과 부담액을 넣습니다. 금액은 통화의 최소 단위 정수입니다.
     *
     * 환율은 1로 둡니다. 미리보기가 환율로 다시 환산하지 않고 저장된 원화 금액을 쓰는지 결과로 드러납니다.
     */
    private fun insertExpense(
        tripId: Long,
        settlementId: Long,
        currency: String,
        amount: Long,
        krwAmount: Long,
        payerTripMemberId: Long,
        shares: List<Share>,
        name: String = "식사",
        paidDate: String = "2026-11-05",
    ): Long {
        val expenseId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, " +
                        "currency, paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, " +
                        "exchange_rate_source, krw_amount, settlement_id, created_at, updated_at) " +
                        "VALUES (?, ?, ?, 'EQUAL', ?, 0, ?, ?, ?::date, ?, ?, 'CARD', 1, 'MANUAL', ?, ?, now(), now()) " +
                        "RETURNING id",
                    Long::class.java,
                    tripId,
                    UUID.randomUUID(),
                    name,
                    amount,
                    amount,
                    currency,
                    paidDate,
                    payerTripMemberId,
                    payerTripMemberId,
                    krwAmount,
                    settlementId,
                ),
            )
        shares.forEach {
            jdbc.update(
                "INSERT INTO expense_share_amount (expense_id, trip_id, trip_member_id, amount, krw_amount, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?, ?, now(), now())",
                expenseId,
                tripId,
                it.tripMemberId,
                it.amount,
                it.krwAmount,
            )
        }
        return expenseId
    }

    /** 원화 1,000원을 관리자가 결제하고 관리자와 참여자가 500원씩 부담한 지출 [count]건을 [settlementId]가 점유하게 한 번에 넣습니다. */
    private fun insertSharedKrwExpenses(
        trip: TripFixture,
        settlementId: Long,
        count: Int,
    ) {
        jdbc.update(
            "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, currency, " +
                "paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, exchange_rate_source, " +
                "krw_amount, settlement_id, created_at, updated_at) " +
                "SELECT ?, gen_random_uuid(), '식사', 'EQUAL'::split_type, 1000, 0, 1000, 'KRW', DATE '2026-11-05', ?, ?, " +
                "'CARD'::payment_method, 1, 'MANUAL'::rate_source, 1000, ?, now(), now() FROM generate_series(1, ?)",
            trip.tripId,
            trip.adminId,
            trip.adminId,
            settlementId,
            count,
        )
        jdbc.update(
            "INSERT INTO expense_share_amount (expense_id, trip_id, trip_member_id, amount, krw_amount, created_at, updated_at) " +
                "SELECT e.id, e.trip_id, m.id, 500, 500, now(), now() FROM expense e JOIN trip_member m ON m.id IN (?, ?) " +
                "WHERE e.settlement_id = ?",
            trip.adminId,
            trip.recorderId,
            settlementId,
        )
    }

    /** 관리자, 참여자, 비로그인 참여자, 나간 회원 순으로 넣어 여행 참여자 ID가 이 순서로 커집니다. */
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
            adminId = addTripMember(tripId, adminMemberId, "민지", "ADMIN", "MEMBER"),
            recorderMemberId = recorderMemberId,
            recorderId = addTripMember(tripId, recorderMemberId, "지훈", "MEMBER", "MEMBER"),
            guestId = addTripMember(tripId, null, "서연", "MEMBER", "GUEST"),
            leftId = addTripMember(tripId, createMember(), "도윤", "MEMBER", "LEFT"),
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
        role: String,
        status: String,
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
        val leftId: Long,
    )
}
