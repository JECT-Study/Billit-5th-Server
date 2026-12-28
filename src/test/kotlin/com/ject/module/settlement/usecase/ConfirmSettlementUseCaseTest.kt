package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.member.usecase.WithdrawMemberUseCase
import com.ject.module.settlement.domain.SettlementDetailResult
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.StartSettlementPreparationCommand
import com.ject.module.settlement.implement.ExpiredSettlementPreparationCleaner
import com.ject.module.settlement.implement.SettlementCalculator
import com.ject.module.trip.domain.TripRepository
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import jakarta.persistence.EntityManagerFactory
import org.hibernate.SessionFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.sql.Connection
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

class ConfirmSettlementUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var confirmSettlementUseCase: ConfirmSettlementUseCase

    @Autowired
    private lateinit var startSettlementPreparationUseCase: StartSettlementPreparationUseCase

    @Autowired
    private lateinit var previewSettlementUseCase: PreviewSettlementUseCase

    @Autowired
    private lateinit var cancelSettlementPreparationUseCase: CancelSettlementPreparationUseCase

    @Autowired
    private lateinit var extendSettlementPreparationLockUseCase: ExtendSettlementPreparationLockUseCase

    @Autowired
    private lateinit var expiredSettlementPreparationCleaner: ExpiredSettlementPreparationCleaner

    @Autowired
    private lateinit var withdrawMemberUseCase: WithdrawMemberUseCase

    @Autowired
    private lateinit var getSettlementDetailUseCase: GetSettlementDetailUseCase

    @Autowired
    private lateinit var tripRepository: TripRepository

    @Autowired
    private lateinit var settlementRepository: SettlementRepository

    @Autowired
    private lateinit var expenseRepository: ExpenseRepository

    @Autowired
    private lateinit var settlementCalculator: SettlementCalculator

    @Autowired
    private lateinit var eventPublisher: ApplicationEventPublisher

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
            deleteNotificationsAfterAsyncEvents()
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

        test("원화 통합으로 미리본 뒤 확정하면 미리보기와 같은 총액과 송금 관계로 발행하고, 포함 지출 연결과 송금 관계를 저장하며 발행 시각을 기록하고 만료 시각을 비우고 지출 점유는 그대로 둔다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            // 원화 30,000원: 관리자가 결제만 하고 참여자가 10,000원, 비로그인 참여자가 20,000원 부담
            val krwExpenseId =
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
            val usdExpenseId =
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
            val jpyExpenseId =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "JPY",
                    amount = 3000,
                    krwAmount = 27000,
                    payerTripMemberId = trip.leftId,
                    shares = listOf(Share(trip.leftId, 3000, 27000)),
                )
            val preview =
                previewSettlementUseCase.preview(trip.adminMemberId, trip.tripId, settlementId, token, SettlementMethod.SINGLE_CURRENCY)
            val before = Instant.now().truncatedTo(ChronoUnit.MICROS)

            // when
            val confirmed = confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY)

            // then
            val settlement = findSettlement(settlementId)
            val transferIds = findTransferIds(settlementId)
            assertSoftly {
                confirmed shouldBe
                    SettlementDetailResult(
                        settlementId = settlementId,
                        tripId = trip.tripId,
                        status = SettlementStatus.IN_PROGRESS,
                        settlementMethod = SettlementMethod.SINGLE_CURRENCY,
                        expenseCount = 3,
                        createdAt = confirmed.createdAt,
                        totals = listOf(total(ExpenseCurrency.KRW, "99000")),
                        hasDeletedRecords = false,
                        tripMemberIds = listOf(trip.adminId, trip.recorderId, trip.guestId, trip.leftId),
                        transfers =
                            listOf(
                                transfer(transferIds[0], trip.leftId, trip.adminId, ExpenseCurrency.KRW, "28000"),
                                transfer(transferIds[1], trip.guestId, trip.adminId, ExpenseCurrency.KRW, "2000"),
                                transfer(transferIds[2], trip.guestId, trip.recorderId, ExpenseCurrency.KRW, "18000"),
                            ),
                    )
                confirmed.totals.map { it.currency to it.amount } shouldBe preview.totals.map { it.currency to it.amount }
                confirmed.transfers.map { listOf(it.senderTripMemberId, it.receiverTripMemberId, it.currency, it.amount) } shouldBe
                    preview.transfers.map { listOf(it.senderTripMemberId, it.receiverTripMemberId, it.currency, it.amount) }
                confirmed.createdAt shouldBeGreaterThanOrEqualTo before
                confirmed.createdAt shouldBeLessThanOrEqualTo Instant.now()

                settlement["status"] shouldBe "IN_PROGRESS"
                settlement["created_at"] shouldBe Timestamp.from(confirmed.createdAt)
                settlement["updated_at"] shouldBe Timestamp.from(confirmed.createdAt)
                settlement["preparation_lock_expires_at"] shouldBe null
                settlement["deleted_at"] shouldBe null
                settlement["settlement_method"] shouldBe "SINGLE_CURRENCY"
                settlement["settlement_currency"] shouldBe "KRW"
                settlement["preparation_lock_owner_trip_member_id"] shouldBe trip.adminId
                settlement["preparation_lock_token"] shouldBe token

                findSettlementExpenses(settlementId) shouldBe
                    listOf(krwExpenseId, usdExpenseId, jpyExpenseId).sorted().map {
                        listOf(it, trip.tripId, Timestamp.from(confirmed.createdAt), Timestamp.from(confirmed.createdAt))
                    }
                findTransfers(settlementId) shouldBe
                    listOf(
                        listOf(trip.tripId, trip.leftId, trip.adminId, "KRW", 28000L, null),
                        listOf(trip.tripId, trip.guestId, trip.adminId, "KRW", 2000L, null),
                        listOf(trip.tripId, trip.guestId, trip.recorderId, "KRW", 18000L, null),
                    )
                listOf(krwExpenseId, usdExpenseId, jpyExpenseId).map { findExpenseSettlementId(it) } shouldBe
                    listOf(settlementId, settlementId, settlementId)
                findSettlementTotals(settlementId) shouldBe listOf(listOf("KRW", 99000L, 3))
                findSettlementBalances(settlementId) shouldContainExactlyInAnyOrder
                    listOf(
                        listOf(trip.adminId, "KRW", 30000L, 0L),
                        listOf(trip.recorderId, "KRW", 42000L, 24000L),
                        listOf(trip.guestId, "KRW", 0L, 20000L),
                        listOf(trip.leftId, "KRW", 27000L, 55000L),
                    )
            }
        }

        test("통화별로 미리본 뒤 확정하면 결제 통화마다 따로 계산한 총액과 송금 관계로 발행하고, 송금액을 통화의 최소 단위 정수로 저장하며 정산 통화는 비워 둔다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            // 원화 30,000원: 관리자가 결제하고 관리자, 참여자, 비로그인 참여자가 10,000원씩 부담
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
            insertExpense(
                trip.tripId,
                settlementId,
                currency = "JPY",
                amount = 3000,
                krwAmount = 27000,
                payerTripMemberId = trip.leftId,
                shares = listOf(Share(trip.leftId, 3000, 27000)),
            )
            val preview =
                previewSettlementUseCase.preview(
                    trip.adminMemberId,
                    trip.tripId,
                    settlementId,
                    token,
                    SettlementMethod.BY_CURRENCY,
                )

            // when
            val confirmed = confirmAsAdmin(trip, settlementId, token, SettlementMethod.BY_CURRENCY)

            // then
            val settlement = findSettlement(settlementId)
            val transferIds = findTransferIds(settlementId)
            assertSoftly {
                confirmed shouldBe
                    SettlementDetailResult(
                        settlementId = settlementId,
                        tripId = trip.tripId,
                        status = SettlementStatus.IN_PROGRESS,
                        settlementMethod = SettlementMethod.BY_CURRENCY,
                        expenseCount = 3,
                        createdAt = confirmed.createdAt,
                        totals =
                            listOf(
                                total(ExpenseCurrency.KRW, "30000"),
                                total(ExpenseCurrency.JPY, "3000"),
                                total(ExpenseCurrency.USD, "30.00"),
                            ),
                        hasDeletedRecords = false,
                        tripMemberIds = listOf(trip.adminId, trip.recorderId, trip.guestId, trip.leftId),
                        transfers =
                            listOf(
                                transfer(transferIds[0], trip.recorderId, trip.adminId, ExpenseCurrency.KRW, "10000"),
                                transfer(transferIds[1], trip.guestId, trip.adminId, ExpenseCurrency.KRW, "10000"),
                                transfer(transferIds[2], trip.adminId, trip.recorderId, ExpenseCurrency.USD, "10.00"),
                                transfer(transferIds[3], trip.leftId, trip.recorderId, ExpenseCurrency.USD, "10.00"),
                            ),
                    )
                confirmed.transfers.map { listOf(it.senderTripMemberId, it.receiverTripMemberId, it.currency, it.amount) } shouldBe
                    preview.transfers.map { listOf(it.senderTripMemberId, it.receiverTripMemberId, it.currency, it.amount) }
                settlement["status"] shouldBe "IN_PROGRESS"
                settlement["settlement_method"] shouldBe "BY_CURRENCY"
                settlement["settlement_currency"] shouldBe null
                settlement["preparation_lock_expires_at"] shouldBe null
                findTransfers(settlementId) shouldBe
                    listOf(
                        listOf(trip.tripId, trip.recorderId, trip.adminId, "KRW", 10000L, null),
                        listOf(trip.tripId, trip.guestId, trip.adminId, "KRW", 10000L, null),
                        listOf(trip.tripId, trip.adminId, trip.recorderId, "USD", 1000L, null),
                        listOf(trip.tripId, trip.leftId, trip.recorderId, "USD", 1000L, null),
                    )
                findSettlementExpenses(settlementId).size shouldBe 3
                findSettlementTotals(settlementId) shouldContainExactlyInAnyOrder
                    listOf(listOf("KRW", 30000L, 1), listOf("USD", 3000L, 1), listOf("JPY", 3000L, 1))
                findSettlementBalances(settlementId) shouldContainExactlyInAnyOrder
                    listOf(
                        listOf(trip.adminId, "KRW", 30000L, 10000L),
                        listOf(trip.adminId, "USD", 0L, 1000L),
                        listOf(trip.recorderId, "KRW", 0L, 10000L),
                        listOf(trip.recorderId, "USD", 3000L, 1000L),
                        listOf(trip.guestId, "KRW", 0L, 10000L),
                        listOf(trip.leftId, "USD", 0L, 1000L),
                        listOf(trip.leftId, "JPY", 3000L, 3000L),
                    )
            }
        }

        test("주고받을 금액이 없으면 어느 정산 방식이든 송금 관계를 저장하지 않고 바로 COMPLETED로 발행하며, 포함 지출 연결과 지출 점유는 남긴다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val krwUnifiedId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            val byCurrencyId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "BY_CURRENCY")
            // 원화 10,000원을 관리자가 결제해 참여자가 부담하고, 7.00달러(10,000원)를 참여자가 결제해 관리자가 부담해 원화로 합치면 서로 상계됨
            val offsetExpenseIds =
                listOf(
                    insertExpense(
                        trip.tripId,
                        krwUnifiedId,
                        currency = "KRW",
                        amount = 10000,
                        krwAmount = 10000,
                        payerTripMemberId = trip.adminId,
                        shares = listOf(Share(trip.recorderId, 10000)),
                    ),
                    insertExpense(
                        trip.tripId,
                        krwUnifiedId,
                        currency = "USD",
                        amount = 700,
                        krwAmount = 10000,
                        payerTripMemberId = trip.recorderId,
                        shares = listOf(Share(trip.adminId, 700, 10000)),
                    ),
                )
            // 5.00달러(7,000원): 관리자가 결제하고 혼자 부담
            val selfPaidExpenseId =
                insertExpense(
                    trip.tripId,
                    byCurrencyId,
                    currency = "USD",
                    amount = 500,
                    krwAmount = 7000,
                    payerTripMemberId = trip.adminId,
                    shares = listOf(Share(trip.adminId, 500, 7000)),
                )

            // when
            val krwUnified = confirmAsAdmin(trip, krwUnifiedId, token, SettlementMethod.SINGLE_CURRENCY)
            val byCurrency = confirmAsAdmin(trip, byCurrencyId, token, SettlementMethod.BY_CURRENCY)

            // then
            assertSoftly {
                krwUnified shouldBe
                    SettlementDetailResult(
                        settlementId = krwUnifiedId,
                        tripId = trip.tripId,
                        status = SettlementStatus.COMPLETED,
                        settlementMethod = SettlementMethod.SINGLE_CURRENCY,
                        expenseCount = 2,
                        createdAt = krwUnified.createdAt,
                        totals = listOf(total(ExpenseCurrency.KRW, "20000")),
                        hasDeletedRecords = false,
                        tripMemberIds = listOf(trip.adminId, trip.recorderId),
                        transfers = emptyList(),
                    )
                byCurrency shouldBe
                    SettlementDetailResult(
                        settlementId = byCurrencyId,
                        tripId = trip.tripId,
                        status = SettlementStatus.COMPLETED,
                        settlementMethod = SettlementMethod.BY_CURRENCY,
                        expenseCount = 1,
                        createdAt = byCurrency.createdAt,
                        totals = listOf(total(ExpenseCurrency.USD, "5.00")),
                        hasDeletedRecords = false,
                        tripMemberIds = listOf(trip.adminId),
                        transfers = emptyList(),
                    )
                listOf(krwUnified, byCurrency).forEach { confirmed ->
                    val settlement = findSettlement(confirmed.settlementId)
                    settlement["status"] shouldBe "COMPLETED"
                    settlement["created_at"] shouldBe Timestamp.from(confirmed.createdAt)
                    settlement["preparation_lock_expires_at"] shouldBe null
                    settlement["deleted_at"] shouldBe null
                }
                count("transfer", trip.tripId) shouldBe 0
                findSettlementExpenses(krwUnifiedId).map { it[0] } shouldBe offsetExpenseIds
                findSettlementExpenses(byCurrencyId).map { it[0] } shouldBe listOf(selfPaidExpenseId)
                (offsetExpenseIds + selfPaidExpenseId).map { findExpenseSettlementId(it) } shouldBe
                    listOf(krwUnifiedId, krwUnifiedId, byCurrencyId)
            }
        }

        test("수령인이 여행을 나갔거나 탈퇴했으면 수령을 확인할 수 없는 송금 관계로, 참여 중인 회원이면 확인할 수 있는 송금 관계로 응답하고 송금 관계는 모두 저장하며, 탈퇴 회원은 정산서 조회 대상에서 뺀다") {
            // given
            val trip = createTrip()
            val withdrawnId = addTripMember(trip.tripId, createMember(), "하준", "MEMBER", "WITHDRAWN")
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "BY_CURRENCY")
            // 통화마다 관리자가 전액 부담하고 결제자만 다름: 원화는 나간 회원, 엔화는 탈퇴 회원, 달러는 참여 중인 회원이 결제
            mapOf("KRW" to trip.leftId, "JPY" to withdrawnId, "USD" to trip.recorderId).forEach { (currency, payerId) ->
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = currency,
                    amount = 1000,
                    krwAmount = 1000,
                    payerTripMemberId = payerId,
                    shares = listOf(Share(trip.adminId, 1000)),
                )
            }

            // when
            val confirmed = confirmAsAdmin(trip, settlementId, token, SettlementMethod.BY_CURRENCY)

            // then
            assertSoftly {
                confirmed.status shouldBe SettlementStatus.IN_PROGRESS
                confirmed.transfers.map { Triple(it.receiverTripMemberId, it.currency, it.isReceivable) } shouldBe
                    listOf(
                        Triple(trip.leftId, ExpenseCurrency.KRW, false),
                        Triple(withdrawnId, ExpenseCurrency.JPY, false),
                        Triple(trip.recorderId, ExpenseCurrency.USD, true),
                    )
                confirmed.tripMemberIds shouldBe listOf(trip.adminId, trip.recorderId, trip.leftId)
                findTransfers(settlementId).size shouldBe 3
            }
        }

        test("송금인과 수령인이 모두 탈퇴한 송금 관계는 저장하되 응답에서 빼고, 그런 송금 관계만 있어도 IN_PROGRESS로 발행한다") {
            // given
            val trip = createTrip()
            val withdrawnPayerId = addTripMember(trip.tripId, createMember(), "하준", "MEMBER", "WITHDRAWN")
            val withdrawnSharerId = addTripMember(trip.tripId, createMember(), "서준", "MEMBER", "WITHDRAWN")
            // 계산기는 여행 참여자 ID가 가장 작은 참여자가 든 그룹의 송금 관계를 먼저 만듦. 남길 관계를 탈퇴 회원보다 ID가 큰 참여자끼리 주고받게 해
            // 응답에서 뺄 관계가 더 작은 송금 ID를 받게 함. 송금 관계를 먼저 거른 뒤 송금 ID를 짝지으면 남길 관계가 뺄 관계의 ID를 받아 실패함
            val payerId = addTripMember(trip.tripId, createMember(), "유나", "MEMBER", "MEMBER")
            val sharerId = addTripMember(trip.tripId, createMember(), "시우", "MEMBER", "MEMBER")
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val mixedId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            val withdrawnOnlyId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            // 두 정산 모두 원화 1,000원을 탈퇴 회원이 결제하고 다른 탈퇴 회원이 부담함. 한 정산에만 참여 중인 두 회원이 주고받는 지출이 더 있음
            listOf(mixedId, withdrawnOnlyId).forEach {
                insertExpense(
                    trip.tripId,
                    it,
                    currency = "KRW",
                    amount = 1000,
                    krwAmount = 1000,
                    payerTripMemberId = withdrawnPayerId,
                    shares = listOf(Share(withdrawnSharerId, 1000)),
                )
            }
            insertExpense(
                trip.tripId,
                mixedId,
                currency = "KRW",
                amount = 6000,
                krwAmount = 6000,
                payerTripMemberId = payerId,
                shares = listOf(Share(sharerId, 6000)),
            )

            // when
            val mixed = confirmAsAdmin(trip, mixedId, token, SettlementMethod.SINGLE_CURRENCY)
            val withdrawnOnly = confirmAsAdmin(trip, withdrawnOnlyId, token, SettlementMethod.SINGLE_CURRENCY)

            // then
            assertSoftly {
                mixed.status shouldBe SettlementStatus.IN_PROGRESS
                mixed.tripMemberIds shouldBe listOf(payerId, sharerId)
                mixed.transfers shouldBe
                    listOf(transfer(findTransferIds(mixedId)[1], sharerId, payerId, ExpenseCurrency.KRW, "6000"))
                findTransfers(mixedId) shouldBe
                    listOf(
                        listOf(trip.tripId, withdrawnSharerId, withdrawnPayerId, "KRW", 1000L, null),
                        listOf(trip.tripId, sharerId, payerId, "KRW", 6000L, null),
                    )

                withdrawnOnly.status shouldBe SettlementStatus.IN_PROGRESS
                withdrawnOnly.tripMemberIds shouldBe emptyList()
                withdrawnOnly.transfers shouldBe emptyList()
                findTransfers(withdrawnOnlyId) shouldBe listOf(listOf(trip.tripId, withdrawnSharerId, withdrawnPayerId, "KRW", 1000L, null))
                findSettlement(withdrawnOnlyId)["status"] shouldBe "IN_PROGRESS"
            }
        }

        test("0원 지출만 포함한 정산을 확정하면 총액 0원과 빈 송금 관계로 바로 COMPLETED로 발행하고 포함 지출 연결을 저장한다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
            // 전액 할인돼 0원인 지출: 관리자가 결제하고 관리자와 참여자가 0원씩 부담
            val expenseId =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "KRW",
                    amount = 0,
                    krwAmount = 0,
                    payerTripMemberId = trip.adminId,
                    shares = listOf(Share(trip.adminId, 0), Share(trip.recorderId, 0)),
                )

            // when
            val confirmed = confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY)

            // then
            assertSoftly {
                confirmed shouldBe
                    SettlementDetailResult(
                        settlementId = settlementId,
                        tripId = trip.tripId,
                        status = SettlementStatus.COMPLETED,
                        settlementMethod = SettlementMethod.SINGLE_CURRENCY,
                        expenseCount = 1,
                        createdAt = confirmed.createdAt,
                        totals = listOf(total(ExpenseCurrency.KRW, "0")),
                        hasDeletedRecords = false,
                        tripMemberIds = listOf(trip.adminId, trip.recorderId),
                        transfers = emptyList(),
                    )
                findSettlement(settlementId)["status"] shouldBe "COMPLETED"
                findSettlementExpenses(settlementId).map { it[0] } shouldBe listOf(expenseId)
                count("transfer", trip.tripId) shouldBe 0
            }
        }

        test(
            "탈퇴 회원이 낀 정산을 송금 관계 없이 바로 COMPLETED로 발행하면 같은 요청에서 탈퇴 회원의 부담액과 정산 결과를 지우고 records_deleted_at을 기록하며, 확정 응답과 정산 상세 조회가 같은 값으로 일부 기록 삭제를 알린다",
        ) {
            // given
            val trip = createTrip()
            val withdrawnId = addTripMember(trip.tripId, createMember(), "하준", "MEMBER", "WITHDRAWN")
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
            // 관리자와 탈퇴 회원이 서로 10,000원씩 결제해 상대가 부담하므로 주고받을 금액이 없음
            val adminPaidExpenseId =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "KRW",
                    amount = 10000,
                    krwAmount = 10000,
                    payerTripMemberId = trip.adminId,
                    shares = listOf(Share(withdrawnId, 10000)),
                )
            val withdrawnPaidExpenseId =
                insertExpense(
                    trip.tripId,
                    settlementId,
                    currency = "KRW",
                    amount = 10000,
                    krwAmount = 10000,
                    payerTripMemberId = withdrawnId,
                    shares = listOf(Share(trip.adminId, 10000)),
                )

            // when
            val confirmed = confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY)
            val detail = getSettlementDetailUseCase.get(trip.adminMemberId, trip.tripId, settlementId)

            // then
            assertSoftly {
                confirmed shouldBe
                    SettlementDetailResult(
                        settlementId = settlementId,
                        tripId = trip.tripId,
                        status = SettlementStatus.COMPLETED,
                        settlementMethod = SettlementMethod.SINGLE_CURRENCY,
                        expenseCount = 2,
                        createdAt = confirmed.createdAt,
                        totals = listOf(total(ExpenseCurrency.KRW, "20000")),
                        hasDeletedRecords = true,
                        tripMemberIds = listOf(trip.adminId),
                        transfers = emptyList(),
                    )
                detail shouldBe confirmed
                findRecordsDeletedAt(settlementId) shouldBe Timestamp.from(confirmed.createdAt)
                findSettlementBalances(settlementId) shouldBe listOf(listOf(trip.adminId, "KRW", 10000L, 10000L))
                findSettlementTotals(settlementId) shouldBe listOf(listOf("KRW", 20000L, 2))
                findSettlementShareMembers(settlementId) shouldBe listOf(trip.adminId)
                findSettlementExpenses(settlementId).map { it[0] } shouldBe listOf(adminPaidExpenseId, withdrawnPaidExpenseId)
                count("transfer", trip.tripId) shouldBe 0
            }
        }

        test("탈퇴 회원이 없이 바로 COMPLETED로 발행하거나 송금 관계가 있어 IN_PROGRESS로 발행하면 확정할 때 기록을 지우지 않고 records_deleted_at을 비워 둔다") {
            // given
            val trip = createTrip()
            val withdrawnId = addTripMember(trip.tripId, createMember(), "하준", "MEMBER", "WITHDRAWN")
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val noWithdrawnId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            val transferId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            // 관리자가 결제하고 혼자 부담해 주고받을 금액이 없음
            insertExpense(
                trip.tripId,
                noWithdrawnId,
                currency = "KRW",
                amount = 5000,
                krwAmount = 5000,
                payerTripMemberId = trip.adminId,
                shares = listOf(Share(trip.adminId, 5000)),
            )
            // 관리자가 결제하고 탈퇴 회원이 부담해 탈퇴 회원이 관리자에게 보낼 송금 관계가 생김
            insertExpense(
                trip.tripId,
                transferId,
                currency = "KRW",
                amount = 8000,
                krwAmount = 8000,
                payerTripMemberId = trip.adminId,
                shares = listOf(Share(withdrawnId, 8000)),
            )

            // when
            val noWithdrawn = confirmAsAdmin(trip, noWithdrawnId, token, SettlementMethod.SINGLE_CURRENCY)
            val withTransfer = confirmAsAdmin(trip, transferId, token, SettlementMethod.SINGLE_CURRENCY)

            // then
            assertSoftly {
                noWithdrawn.status shouldBe SettlementStatus.COMPLETED
                noWithdrawn.hasDeletedRecords shouldBe false
                findRecordsDeletedAt(noWithdrawnId) shouldBe null
                findSettlementBalances(noWithdrawnId) shouldBe listOf(listOf(trip.adminId, "KRW", 5000L, 5000L))

                withTransfer.status shouldBe SettlementStatus.IN_PROGRESS
                withTransfer.hasDeletedRecords shouldBe false
                findRecordsDeletedAt(transferId) shouldBe null
                findSettlementBalances(transferId) shouldContainExactlyInAnyOrder
                    listOf(listOf(trip.adminId, "KRW", 8000L, 0L), listOf(withdrawnId, "KRW", 0L, 8000L))
                findSettlementShareMembers(transferId) shouldBe listOf(withdrawnId)
                findTransfers(transferId) shouldBe listOf(listOf(trip.tripId, withdrawnId, trip.adminId, "KRW", 8000L, null))
            }
        }

        test("만료됐거나 만료 시각이 없거나 삭제됐거나 이미 발행됐거나 토큰이 다르거나 요청한 관리자가 시작한 준비가 아니면 미리보기 여부와 관계없이 409 준비 오류로 거절하고 아무것도 저장하지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val cases =
                listOf("SINGLE_CURRENCY", null)
                    .flatMap { method ->
                        val previewed = if (method == null) "미리보기 안 함" else "미리봄"
                        listOf(
                            "만료됨, $previewed" to
                                insertSettlement(
                                    trip.tripId,
                                    trip.adminId,
                                    token,
                                    Instant.now().minusSeconds(1),
                                    settlementMethod = method,
                                ),
                            "만료 시각 없음, $previewed" to
                                insertSettlement(trip.tripId, trip.adminId, token, expiresAt = null, settlementMethod = method),
                            "삭제됨, $previewed" to
                                insertSettlement(trip.tripId, trip.adminId, token, valid, deleted = true, settlementMethod = method),
                            "발행됨, $previewed" to
                                insertSettlement(
                                    trip.tripId,
                                    trip.adminId,
                                    token,
                                    valid,
                                    status = "IN_PROGRESS",
                                    settlementMethod = method,
                                ),
                            "정산 완료, $previewed" to
                                insertSettlement(trip.tripId, trip.adminId, token, valid, status = "COMPLETED", settlementMethod = method),
                            "발행 뒤 취소, $previewed" to
                                insertSettlement(trip.tripId, trip.adminId, token, valid, status = "CANCELED", settlementMethod = method),
                            "토큰이 다름, $previewed" to
                                insertSettlement(trip.tripId, trip.adminId, UUID.randomUUID(), valid, settlementMethod = method),
                            "관리자를 넘기기 전 다른 참여자가 시작함, $previewed" to
                                insertSettlement(trip.tripId, trip.recorderId, token, valid, settlementMethod = method),
                        )
                    }.toMap()
            val expenseIds = cases.mapValues { (_, id) -> insertSharedKrwExpense(trip, id) }
            val before = cases.mapValues { (_, id) -> findSettlement(id) }

            // when
            val failures =
                cases.mapValues { (_, settlementId) ->
                    shouldThrow<BusinessException> { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) }.errorCode
                }

            // then
            assertSoftly {
                failures shouldBe cases.mapValues { SettlementErrorCode.PREPARATION_INVALID }
                cases.mapValues { (_, id) -> findSettlement(id) } shouldBe before
                count("settlement_expense", trip.tripId) shouldBe 0
                count("transfer", trip.tripId) shouldBe 0
                expenseIds.mapValues { (_, id) -> findExpenseSettlementId(id) } shouldBe cases
            }
        }

        test("정산을 확정하면 지출과 부담액을 스냅샷으로 저장하고, 뒤에 지출 원본이 바뀌어도 스냅샷은 그대로다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
            val expenseId = insertSharedKrwExpense(trip, settlementId)
            val expense = findExpenseValues("expense", "id", expenseId)
            val shares = findShares("SELECT trip_member_id, amount, krw_amount FROM expense_share_amount WHERE expense_id = ?", expenseId)

            // when
            confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY)
            jdbc.update("UPDATE expense SET name = '수정', amount = amount + 1, krw_amount = krw_amount + 1 WHERE id = ?", expenseId)
            jdbc.update("UPDATE expense_share_amount SET amount = amount + 1 WHERE expense_id = ?", expenseId)

            // then
            assertSoftly {
                findExpenseValues("settlement_expense", "expense_id", expenseId) shouldBe expense
                shares.isEmpty() shouldBe false
                findShares(
                    "SELECT s.trip_member_id, s.amount, s.krw_amount FROM settlement_expense_share s " +
                        "JOIN settlement_expense se ON se.id = s.settlement_expense_id WHERE se.expense_id = ?",
                    expenseId,
                ) shouldBe shares
            }
        }

        test("이미 발행한 정산을 같은 토큰으로 다시 확정하면 409 준비 오류로 거절하고 포함 지출 연결과 송금 관계를 다시 저장하지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
            val expenseId = insertSharedKrwExpense(trip, settlementId)
            confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY)
            val settlement = findSettlement(settlementId)
            val settlementExpenses = findSettlementExpenses(settlementId)
            val transferIds = findTransferIds(settlementId)

            // when
            val errorCode =
                shouldThrow<BusinessException> { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) }.errorCode

            // then
            assertSoftly {
                errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                transferIds.size shouldBe 1
                findTransferIds(settlementId) shouldBe transferIds
                findSettlementExpenses(settlementId) shouldBe settlementExpenses
                findSettlement(settlementId) shouldBe settlement
                findExpenseSettlementId(expenseId) shouldBe settlementId
            }
        }

        test("만료 시각 직전까지는 확정해 그 시각을 마이크로초 단위의 발행 시각으로 기록하고, 만료 시각과 같은 순간부터는 409 준비 오류로 거절하고 발행하지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val expiresAt = Instant.parse("2026-11-05T03:15:00Z")
            val beforeExpiryId = insertSettlement(trip.tripId, trip.adminId, token, expiresAt, settlementMethod = "SINGLE_CURRENCY")
            val expiredNows = mapOf("같은 순간" to expiresAt, "직후" to expiresAt.plusNanos(1000))
            val expiredIds =
                expiredNows.mapValues {
                    insertSettlement(
                        trip.tripId,
                        trip.adminId,
                        token,
                        expiresAt,
                        settlementMethod = "SINGLE_CURRENCY",
                    )
                }
            (expiredIds.values + beforeExpiryId).forEach { insertSharedKrwExpense(trip, it) }

            // when
            val confirmed = confirmAt(expiresAt.minusNanos(1), trip, beforeExpiryId, token)
            val errorCodes =
                expiredNows.mapValues { (moment, now) ->
                    shouldThrow<BusinessException> { confirmAt(now, trip, expiredIds.getValue(moment), token) }.errorCode
                }

            // then
            assertSoftly {
                confirmed.createdAt shouldBe Instant.parse("2026-11-05T03:14:59.999999Z")
                findSettlement(beforeExpiryId)["status"] shouldBe "IN_PROGRESS"
                findSettlement(beforeExpiryId)["created_at"] shouldBe Timestamp.from(Instant.parse("2026-11-05T03:14:59.999999Z"))
                errorCodes shouldBe expiredNows.mapValues { SettlementErrorCode.PREPARATION_INVALID }
                expiredIds.mapValues { (_, id) -> findSettlement(id)["status"] } shouldBe expiredNows.mapValues { "DRAFT" }
                expiredIds.values.sumOf { findTransferIds(it).size } shouldBe 0
            }
        }

        test("미리보기를 하지 않았거나 요청한 정산 방식이 마지막 미리보기의 방식과 다르면 409 미리보기 불일치로 거절하고 아무것도 저장하지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val notPreviewedId = insertSettlement(trip.tripId, trip.adminId, token, valid)
            val otherMethodId = insertSettlement(trip.tripId, trip.adminId, token, valid)
            val changedMethodId = insertSettlement(trip.tripId, trip.adminId, token, valid)
            val settlementIds = listOf(notPreviewedId, otherMethodId, changedMethodId)
            val expenseIds = settlementIds.map { insertSharedKrwExpense(trip, it) }
            previewSettlementUseCase.preview(trip.adminMemberId, trip.tripId, otherMethodId, token, SettlementMethod.BY_CURRENCY)
            previewSettlementUseCase.preview(trip.adminMemberId, trip.tripId, changedMethodId, token, SettlementMethod.SINGLE_CURRENCY)
            previewSettlementUseCase.preview(trip.adminMemberId, trip.tripId, changedMethodId, token, SettlementMethod.BY_CURRENCY)
            val before = settlementIds.map { findSettlement(it) }

            // when
            val failures =
                mapOf(
                    "미리보기를 하지 않음" to notPreviewedId,
                    "미리본 방식과 다름" to otherMethodId,
                    "다른 방식으로 다시 미리본 뒤 이전 방식으로 확정함" to changedMethodId,
                ).mapValues { (_, settlementId) ->
                    shouldThrow<BusinessException> { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) }.errorCode
                }

            // then
            assertSoftly {
                failures.values.toSet() shouldBe setOf(SettlementErrorCode.PREVIEW_MISMATCH)
                settlementIds.map { findSettlement(it) } shouldBe before
                count("settlement_expense", trip.tripId) shouldBe 0
                count("transfer", trip.tripId) shouldBe 0
                expenseIds.map { findExpenseSettlementId(it) } shouldBe settlementIds
            }
        }

        test("미리보기 불일치로 거절된 뒤에도 준비는 그대로여서, 마지막 미리보기의 방식으로 다시 확정하면 발행한다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            insertSharedKrwExpense(trip, settlementId)
            previewSettlementUseCase.preview(trip.adminMemberId, trip.tripId, settlementId, token, SettlementMethod.BY_CURRENCY)
            shouldThrow<BusinessException> { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) }

            // when
            val confirmed = confirmAsAdmin(trip, settlementId, token, SettlementMethod.BY_CURRENCY)

            // then
            assertSoftly {
                confirmed.status shouldBe SettlementStatus.IN_PROGRESS
                confirmed.settlementMethod shouldBe SettlementMethod.BY_CURRENCY
                findSettlement(settlementId)["status"] shouldBe "IN_PROGRESS"
                findTransfers(settlementId) shouldBe listOf(listOf(trip.tripId, trip.recorderId, trip.adminId, "KRW", 6000L, null))
            }
        }

        test("여행이 없거나 삭제됐거나 정산이 없거나 다른 여행의 정산이면 404, 참여 중인 관리자가 아니면 정산이 없어도 403으로 거절하고 발행하지 않는다") {
            // given
            val trip = createTrip()
            val otherTrip = createTrip()
            val deletedTrip = createTrip()
            val withdrawnAdminTrip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            val otherTripSettlementId =
                insertSettlement(otherTrip.tripId, otherTrip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            val deletedTripSettlementId =
                insertSettlement(deletedTrip.tripId, deletedTrip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            val withdrawnAdminSettlementId =
                insertSettlement(withdrawnAdminTrip.tripId, withdrawnAdminTrip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            insertSharedKrwExpense(trip, settlementId)
            insertSharedKrwExpense(otherTrip, otherTripSettlementId)
            insertSharedKrwExpense(deletedTrip, deletedTripSettlementId)
            insertSharedKrwExpense(withdrawnAdminTrip, withdrawnAdminSettlementId)
            jdbc.update("UPDATE trip SET deleted_at = now() WHERE id = ?", deletedTrip.tripId)
            jdbc.update("UPDATE trip_member SET status = 'WITHDRAWN' WHERE id = ?", withdrawnAdminTrip.adminId)
            val outsiderMemberId = createMember()
            val leftMemberId =
                checkNotNull(jdbc.queryForObject("SELECT member_id FROM trip_member WHERE id = ?", Long::class.java, trip.leftId))
            val settlementIds = listOf(settlementId, otherTripSettlementId, deletedTripSettlementId, withdrawnAdminSettlementId)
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
                    "여행에 참여하지 않은 회원" to Triple(outsiderMemberId, trip.tripId, settlementId),
                    "여행을 나간 회원" to Triple(leftMemberId, trip.tripId, settlementId),
                    "탈퇴한 관리자" to Triple(withdrawnAdminTrip.adminMemberId, withdrawnAdminTrip.tripId, withdrawnAdminSettlementId),
                ).mapValues { (_, request) ->
                    shouldThrow<BusinessException> {
                        confirmSettlementUseCase.confirm(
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
                        "여행에 참여하지 않은 회원" to CommonErrorCode.FORBIDDEN,
                        "여행을 나간 회원" to CommonErrorCode.FORBIDDEN,
                        "탈퇴한 관리자" to CommonErrorCode.FORBIDDEN,
                    )
                settlementIds.map { findSettlement(it) } shouldBe before
                settlementIds.sumOf { findTransferIds(it).size + findSettlementExpenses(it).size } shouldBe 0
            }
        }

        test("송금 관계 저장이 실패하면 먼저 저장한 포함 지출 연결까지 롤백해 준비 상태 그대로 남고, 실패 원인이 사라진 뒤 다시 확정하면 발행한다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
            val expenseId = insertSharedKrwExpense(trip, settlementId)
            val before = findSettlement(settlementId)

            // when
            jdbc.execute("ALTER TABLE transfer ADD CONSTRAINT ck_transfer_test_reject CHECK (trip_id <> ${trip.tripId}) NOT VALID")
            try {
                shouldThrow<DataIntegrityViolationException> { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) }
            } finally {
                jdbc.execute("ALTER TABLE transfer DROP CONSTRAINT ck_transfer_test_reject")
            }
            val afterFailure = findSettlement(settlementId)
            val savedAfterFailure = count("settlement_expense", trip.tripId) + count("transfer", trip.tripId)
            val occupiedAfterFailure = findExpenseSettlementId(expenseId)
            val confirmed = confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY)

            // then
            assertSoftly {
                afterFailure shouldBe before
                savedAfterFailure shouldBe 0
                occupiedAfterFailure shouldBe settlementId
                confirmed.status shouldBe SettlementStatus.IN_PROGRESS
                findSettlementExpenses(settlementId).map { it[0] } shouldBe listOf(expenseId)
                findTransferIds(settlementId).size shouldBe 1
            }
        }

        test("발행 상태 전환이 실패하면 먼저 저장한 포함 지출 연결과 송금 관계까지 롤백해 준비 상태 그대로 남는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
            val expenseId = insertSharedKrwExpense(trip, settlementId)
            val before = findSettlement(settlementId)

            // when
            jdbc.execute(
                "ALTER TABLE settlement ADD CONSTRAINT ck_settlement_test_reject CHECK (id <> $settlementId OR created_at IS NULL) NOT VALID",
            )
            try {
                shouldThrow<DataIntegrityViolationException> { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) }
            } finally {
                jdbc.execute("ALTER TABLE settlement DROP CONSTRAINT ck_settlement_test_reject")
            }

            // then
            assertSoftly {
                findSettlement(settlementId) shouldBe before
                count("settlement_expense", trip.tripId) shouldBe 0
                count("transfer", trip.tripId) shouldBe 0
                findExpenseSettlementId(expenseId) shouldBe settlementId
            }
        }

        test("부담액 합계가 결제액과 다른 지출이 있거나 점유한 지출이 없어 계산할 수 없으면 예외를 던지고 발행하지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val mismatchedId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            val emptyId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            // 결제액은 12,000원인데 부담액은 6,000원만 저장된 지출
            insertExpense(
                trip.tripId,
                mismatchedId,
                currency = "KRW",
                amount = 12000,
                krwAmount = 12000,
                payerTripMemberId = trip.adminId,
                shares = listOf(Share(trip.recorderId, 6000)),
            )
            val before = listOf(mismatchedId, emptyId).map { findSettlement(it) }

            // when
            listOf(mismatchedId, emptyId).forEach {
                shouldThrow<IllegalArgumentException> { confirmAsAdmin(trip, it, token, SettlementMethod.SINGLE_CURRENCY) }
            }

            // then
            assertSoftly {
                listOf(mismatchedId, emptyId).map { findSettlement(it) } shouldBe before
                count("settlement_expense", trip.tripId) shouldBe 0
                count("transfer", trip.tripId) shouldBe 0
            }
        }

        test("같은 확정 요청 두 개가 겹치면 먼저 정산 행을 잠근 요청만 발행하고, 뒤따른 요청은 409 준비 오류로 거절해 포함 지출 연결과 송금 관계를 한 번만 저장한다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
            val expenseId = insertSharedKrwExpense(trip, settlementId)

            // when
            val (first, second) =
                inLockQueueOrder(
                    settlementId,
                    { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) },
                    { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) },
                )

            // then
            val confirmed = first.getOrThrow() as SettlementDetailResult
            assertSoftly {
                (second.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                findTransferIds(settlementId) shouldBe confirmed.transfers.map { it.transferId }
                findTransfers(settlementId) shouldBe listOf(listOf(trip.tripId, trip.recorderId, trip.adminId, "KRW", 6000L, null))
                findSettlementExpenses(settlementId).map { it[0] } shouldBe listOf(expenseId)
                findSettlement(settlementId)["status"] shouldBe "IN_PROGRESS"
                findSettlement(settlementId)["created_at"] shouldBe Timestamp.from(confirmed.createdAt)
                findExpenseSettlementId(expenseId) shouldBe settlementId
            }
        }

        test("취소가 먼저 정산 행을 잠그면 확정은 취소가 끝난 뒤 409 준비 오류로 거절하고 아무것도 저장하지 않으며 지출 점유는 풀린다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
            val expenseId = insertSharedKrwExpense(trip, settlementId)

            // when
            val (cancel, confirm) =
                inLockQueueOrder(
                    settlementId,
                    { cancelSettlementPreparationUseCase.cancel(trip.adminMemberId, trip.tripId, settlementId, token) },
                    { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) },
                )

            // then
            val settlement = findSettlement(settlementId)
            assertSoftly {
                cancel.isSuccess shouldBe true
                (confirm.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                settlement["status"] shouldBe "DRAFT"
                settlement["created_at"] shouldBe null
                (settlement["deleted_at"] != null) shouldBe true
                count("settlement_expense", trip.tripId) shouldBe 0
                count("transfer", trip.tripId) shouldBe 0
                findExpenseSettlementId(expenseId) shouldBe null
            }
        }

        test("관리자 탈퇴가 먼저 정산 행을 잠그면 확정은 탈퇴가 끝난 뒤 409 준비 오류로 거절해 삭제된 여행에 발행하지 않고, 확정이 먼저 잠그면 발행한 정산이 남는다") {
            listOf(true, false).forEach { withdrawFirst ->
                // given
                val trip = createTrip()
                val token = UUID.randomUUID()
                val settlementId =
                    insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
                val expenseId = insertSharedKrwExpense(trip, settlementId)
                val withdraw = { withdrawMemberUseCase.withdraw(trip.adminMemberId, emptySet(), null) as Any }
                val confirm = { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) as Any }

                // when
                val (first, second) =
                    inLockQueueOrder(settlementId, if (withdrawFirst) withdraw else confirm, if (withdrawFirst) confirm else withdraw)

                // then
                val settlement = findSettlement(settlementId)
                assertSoftly {
                    first.isSuccess shouldBe true
                    jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM trip WHERE id = ?", Boolean::class.java, trip.tripId) shouldBe
                        true
                    if (withdrawFirst) {
                        (second.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                        settlement["status"] shouldBe "DRAFT"
                        (settlement["deleted_at"] != null) shouldBe true
                        count("transfer", trip.tripId) shouldBe 0
                        findExpenseSettlementId(expenseId) shouldBe null
                    } else {
                        second.isSuccess shouldBe true
                        settlement["status"] shouldBe "IN_PROGRESS"
                        settlement["deleted_at"] shouldBe null
                        findExpenseSettlementId(expenseId) shouldBe settlementId
                    }
                }
            }
        }

        test("확정이 먼저 정산 행을 잠그면 발행하고, 뒤따른 취소는 409 준비 오류로 거절해 발행한 정산, 송금 관계와 지출 점유가 그대로 남는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
            val expenseId = insertSharedKrwExpense(trip, settlementId)

            // when
            val (confirm, cancel) =
                inLockQueueOrder(
                    settlementId,
                    { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) },
                    { cancelSettlementPreparationUseCase.cancel(trip.adminMemberId, trip.tripId, settlementId, token) },
                )

            // then
            val settlement = findSettlement(settlementId)
            assertSoftly {
                (confirm.getOrThrow() as SettlementDetailResult).status shouldBe SettlementStatus.IN_PROGRESS
                (cancel.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                settlement["status"] shouldBe "IN_PROGRESS"
                settlement["deleted_at"] shouldBe null
                findTransferIds(settlementId).size shouldBe 1
                findSettlementExpenses(settlementId).map { it[0] } shouldBe listOf(expenseId)
                findExpenseSettlementId(expenseId) shouldBe settlementId
            }
        }

        test("만료 정리가 먼저 정산 행을 잠가 만료된 준비를 정리하면 확정은 정리가 끝난 뒤 409 준비 오류로 거절하고 아무것도 저장하지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
            val expenseId = insertSharedKrwExpense(trip, settlementId)

            // when
            val (cleanedUp, confirm) =
                inLockQueueOrder(
                    settlementId,
                    { expiredSettlementPreparationCleaner.cleanUp(trip.tripId, settlementId) },
                    { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) },
                    beforeCommit = { expirePreparation(it, settlementId) },
                )

            // then
            val settlement = findSettlement(settlementId)
            assertSoftly {
                cleanedUp.getOrThrow() shouldBe true
                (confirm.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                settlement["status"] shouldBe "DRAFT"
                (settlement["deleted_at"] != null) shouldBe true
                count("settlement_expense", trip.tripId) shouldBe 0
                count("transfer", trip.tripId) shouldBe 0
                findExpenseSettlementId(expenseId) shouldBe null
            }
        }

        test("확정이 먼저 정산 행을 잠그면 발행하고, 원래 만료 시각이 지난 뒤에 뒤따른 만료 정리는 발행한 정산을 정리하지 않아 송금 관계와 지출 점유가 그대로 남는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
            val expenseId = insertSharedKrwExpense(trip, settlementId)
            val afterExpiry = Clock.fixed(Instant.now().plusSeconds(3600), ZoneOffset.UTC)
            val cleanerAfterExpiry = ExpiredSettlementPreparationCleaner(settlementRepository, expenseRepository, afterExpiry)

            // when
            val (confirm, cleanedUp) =
                inLockQueueOrder(
                    settlementId,
                    { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) },
                    { checkNotNull(transactionTemplate.execute { cleanerAfterExpiry.cleanUp(trip.tripId, settlementId) }) },
                )

            // then
            val settlement = findSettlement(settlementId)
            assertSoftly {
                (confirm.getOrThrow() as SettlementDetailResult).status shouldBe SettlementStatus.IN_PROGRESS
                cleanedUp.getOrThrow() shouldBe false
                settlement["status"] shouldBe "IN_PROGRESS"
                settlement["deleted_at"] shouldBe null
                settlement["preparation_lock_expires_at"] shouldBe null
                findTransferIds(settlementId).size shouldBe 1
                findExpenseSettlementId(expenseId) shouldBe settlementId
            }
        }

        test("정산 행 잠금을 기다리는 동안 만료 시각이 지나면 확정은 409 준비 오류로 거절하고 아무것도 저장하지 않으며, 뒤따른 만료 정리가 지출 점유를 푼다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId =
                insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180), settlementMethod = "SINGLE_CURRENCY")
            val expenseId = insertSharedKrwExpense(trip, settlementId)

            // when
            val (confirm, cleanedUp) =
                inLockQueueOrder(
                    settlementId,
                    { confirmAsAdmin(trip, settlementId, token, SettlementMethod.SINGLE_CURRENCY) },
                    { expiredSettlementPreparationCleaner.cleanUp(trip.tripId, settlementId) },
                    beforeCommit = { expirePreparation(it, settlementId) },
                )

            // then
            val settlement = findSettlement(settlementId)
            assertSoftly {
                (confirm.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                cleanedUp.getOrThrow() shouldBe true
                settlement["status"] shouldBe "DRAFT"
                (settlement["deleted_at"] != null) shouldBe true
                count("settlement_expense", trip.tripId) shouldBe 0
                count("transfer", trip.tripId) shouldBe 0
                findExpenseSettlementId(expenseId) shouldBe null
            }
        }

        test("다른 방식의 미리보기가 먼저 정산 행을 잠그면 확정은 409 미리보기 불일치로 거절하고, 확정이 먼저 잠그면 발행한 뒤 미리보기를 409 준비 오류로 거절해 발행한 방식이 남는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val previewFirstId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            val confirmFirstId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            listOf(previewFirstId, confirmFirstId).forEach { insertSharedKrwExpense(trip, it) }
            val preview = { id: Long ->
                previewSettlementUseCase.preview(trip.adminMemberId, trip.tripId, id, token, SettlementMethod.BY_CURRENCY)
            }
            val confirm = { id: Long -> confirmAsAdmin(trip, id, token, SettlementMethod.SINGLE_CURRENCY) }

            // when
            val (previewedFirst, confirmedSecond) =
                inLockQueueOrder(
                    previewFirstId,
                    { preview(previewFirstId) },
                    { confirm(previewFirstId) },
                )
            val (confirmedFirst, previewedSecond) =
                inLockQueueOrder(
                    confirmFirstId,
                    { confirm(confirmFirstId) },
                    { preview(confirmFirstId) },
                )

            // then
            assertSoftly {
                previewedFirst.isSuccess shouldBe true
                (confirmedSecond.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.PREVIEW_MISMATCH
                findSettlement(previewFirstId)["status"] shouldBe "DRAFT"
                findSettlement(previewFirstId)["settlement_method"] shouldBe "BY_CURRENCY"
                findTransferIds(previewFirstId).size + findSettlementExpenses(previewFirstId).size shouldBe 0

                (confirmedFirst.getOrThrow() as SettlementDetailResult).settlementMethod shouldBe SettlementMethod.SINGLE_CURRENCY
                (previewedSecond.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                findSettlement(confirmFirstId)["status"] shouldBe "IN_PROGRESS"
                findSettlement(confirmFirstId)["settlement_method"] shouldBe "SINGLE_CURRENCY"
                findSettlement(confirmFirstId)["settlement_currency"] shouldBe "KRW"
                findTransferIds(confirmFirstId).size shouldBe 1
            }
        }

        test("연장이 먼저 정산 행을 잠그면 연장한 뒤 발행하고, 확정이 먼저 잠그면 발행한 뒤 연장을 409 준비 오류로 거절해 어느 순서든 만료 시각이 비어 있다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val extendFirstId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            val confirmFirstId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            listOf(extendFirstId, confirmFirstId).forEach { insertSharedKrwExpense(trip, it) }
            val extend = { id: Long -> extendSettlementPreparationLockUseCase.extend(trip.adminMemberId, trip.tripId, id, token) }
            val confirm = { id: Long -> confirmAsAdmin(trip, id, token, SettlementMethod.SINGLE_CURRENCY) }

            // when
            val (extendedFirst, confirmedSecond) = inLockQueueOrder(extendFirstId, { extend(extendFirstId) }, { confirm(extendFirstId) })
            val (confirmedFirst, extendedSecond) = inLockQueueOrder(confirmFirstId, { confirm(confirmFirstId) }, { extend(confirmFirstId) })

            // then
            assertSoftly {
                extendedFirst.isSuccess shouldBe true
                confirmedSecond.isSuccess shouldBe true
                confirmedFirst.isSuccess shouldBe true
                (extendedSecond.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                listOf(extendFirstId, confirmFirstId).map { findSettlement(it)["status"] } shouldBe listOf("IN_PROGRESS", "IN_PROGRESS")
                listOf(extendFirstId, confirmFirstId).map { findSettlement(it)["preparation_lock_expires_at"] } shouldBe listOf(null, null)
            }
        }

        test("같은 지출로 다른 정산 준비를 시작하는 요청과 겹치면 어느 쪽이 먼저 지출 행을 잠그든 확정은 발행하고, 준비 시작은 409 SETTLEMENT_EXPENSE_UNAVAILABLE로 거절해 지출 점유가 그대로 남는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val confirmFirstId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            val startFirstId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            // 정산마다 지출 두 건을 점유함. 잡아 둔 높은 ID 지출 앞에서 두 요청이 줄을 서고, 낮은 ID 지출은 먼저 온 요청이 잠근 상태로 기다림
            // 고른 지출이 모두 점유돼 있으면 준비 시작은 지출 행을 잠그지 않고 바로 409로 끝날 수 있으므로, 점유되지 않은 낮은 ID 지출을 함께 골라 잠그게 함
            val freeExpenseIds = listOf(confirmFirstId, startFirstId).associateWith { insertSharedKrwExpense(trip, settlementId = null) }
            val expenseIds = listOf(confirmFirstId, startFirstId).associateWith { id -> List(2) { insertSharedKrwExpense(trip, id) } }
            val confirm = { id: Long -> confirmAsAdmin(trip, id, token, SettlementMethod.SINGLE_CURRENCY) }
            val start = { id: Long ->
                startSettlementPreparationUseCase.start(
                    trip.adminMemberId,
                    trip.tripId,
                    StartSettlementPreparationCommand(listOf(freeExpenseIds.getValue(id)) + expenseIds.getValue(id)),
                )
            }

            // when
            val (confirmedFirst, startedSecond) =
                inLockQueueOrder(
                    expenseIds.getValue(confirmFirstId).last(),
                    { confirm(confirmFirstId) },
                    { start(confirmFirstId) },
                    table = "expense",
                )
            val (startedFirst, confirmedSecond) =
                inLockQueueOrder(
                    expenseIds.getValue(startFirstId).last(),
                    { start(startFirstId) },
                    { confirm(startFirstId) },
                    table = "expense",
                )

            // then
            assertSoftly {
                (confirmedFirst.getOrThrow() as SettlementDetailResult).status shouldBe SettlementStatus.IN_PROGRESS
                (confirmedSecond.getOrThrow() as SettlementDetailResult).status shouldBe SettlementStatus.IN_PROGRESS
                (startedSecond.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.EXPENSE_UNAVAILABLE
                (startedFirst.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.EXPENSE_UNAVAILABLE
                count("settlement", trip.tripId) shouldBe 2
                freeExpenseIds.values.map { findExpenseSettlementId(it) } shouldBe listOf(null, null)
                expenseIds.forEach { (settlementId, ids) ->
                    findSettlementExpenses(settlementId).map { it[0] } shouldBe ids
                    ids.map { findExpenseSettlementId(it) } shouldBe listOf(settlementId, settlementId)
                    findTransferIds(settlementId).size shouldBe 1
                }
            }
        }

        test("대상 지출이 512건이어도 3건일 때와 같은 횟수의 SQL로 확정하고 포함 지출 연결을 모두 저장한다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val fewId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            val manyId = insertSettlement(trip.tripId, trip.adminId, token, valid, settlementMethod = "SINGLE_CURRENCY")
            // 지출마다 원화 1,000원: 관리자가 결제하고 관리자와 참여자가 500원씩 부담
            insertSharedKrwExpenses(trip, fewId, count = 3)
            insertSharedKrwExpenses(trip, manyId, count = 512)
            val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
            statistics.isStatisticsEnabled = true

            // when
            val (fewStatements, manyStatements, many) =
                try {
                    // 확정 뒤 비동기로 저장하는 알림의 SQL도 통계에 잡히므로, 알림 처리가 끝난 뒤에 세어 두 경우 모두 같은 알림 SQL을 포함합니다.
                    statistics.clear()
                    confirmAsAdmin(trip, fewId, token, SettlementMethod.SINGLE_CURRENCY)
                    awaitAsyncEvents()
                    val fewStatements = statistics.prepareStatementCount
                    statistics.clear()
                    val many = confirmAsAdmin(trip, manyId, token, SettlementMethod.SINGLE_CURRENCY)
                    awaitAsyncEvents()
                    Triple(fewStatements, statistics.prepareStatementCount, many)
                } finally {
                    statistics.isStatisticsEnabled = false
                }

            // then
            val occupiedExpenseIds =
                jdbc.queryForList("SELECT id FROM expense WHERE settlement_id = ? ORDER BY id", Long::class.java, manyId)
            assertSoftly {
                fewStatements shouldBeGreaterThan 0L
                manyStatements shouldBe fewStatements
                many.expenseCount shouldBe 512
                many.totals shouldBe listOf(total(ExpenseCurrency.KRW, "512000"))
                findTransfers(manyId) shouldBe listOf(listOf(trip.tripId, trip.recorderId, trip.adminId, "KRW", 256000L, null))
                findSettlementExpenses(manyId).map { it[0] } shouldBe occupiedExpenseIds
                findSettlementExpenses(fewId).size shouldBe 3
            }
        }
    }

    /** 관리자가 [token]으로 [settlementId]의 정산 준비를 [settlementMethod]로 확정합니다. */
    private fun confirmAsAdmin(
        trip: TripFixture,
        settlementId: Long,
        token: UUID,
        settlementMethod: SettlementMethod,
    ): SettlementDetailResult = confirmSettlementUseCase.confirm(trip.adminMemberId, trip.tripId, settlementId, token, settlementMethod)

    /** 서버 시각을 [now]로 고정하고 관리자가 [token]으로 [settlementId]의 정산 준비를 원화 통합으로 확정합니다. */
    private fun confirmAt(
        now: Instant,
        trip: TripFixture,
        settlementId: Long,
        token: UUID,
    ): SettlementDetailResult {
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val useCase =
            ConfirmSettlementUseCase(tripRepository, settlementRepository, expenseRepository, settlementCalculator, eventPublisher, clock)
        return checkNotNull(
            transactionTemplate.execute {
                useCase.confirm(trip.adminMemberId, trip.tripId, settlementId, token, SettlementMethod.SINGLE_CURRENCY)
            },
        )
    }

    private fun total(
        currency: ExpenseCurrency,
        amount: String,
    ) = SettlementDetailResult.Total(currency, BigDecimal(amount))

    /** 아직 수령을 확인하지 않았고 수령을 확인할 수 있는 송금 관계입니다. */
    private fun transfer(
        transferId: Long,
        senderTripMemberId: Long,
        receiverTripMemberId: Long,
        currency: ExpenseCurrency,
        amount: String,
    ) = SettlementDetailResult.Transfer(
        transferId = transferId,
        senderTripMemberId = senderTripMemberId,
        receiverTripMemberId = receiverTripMemberId,
        currency = currency,
        amount = BigDecimal(amount),
        receivedAt = null,
        isReceivable = true,
    )

    /**
     * 다른 트랜잭션에서 [table]의 [rowId] 행을 잠근 채 [first]가 그 잠금을 기다리게 한 뒤 [second]도 기다리게 하고, [beforeCommit]을 실행한 다음 커밋합니다.
     * PostgreSQL은 같은 행을 기다린 순서대로 잠금을 넘기므로 [first]가 먼저 끝난 뒤 [second]가 실행됩니다.
     * [second]가 [first]가 이미 잡은 다른 행에서 기다려도 [first]가 끝난 뒤 실행됩니다.
     */
    private fun inLockQueueOrder(
        rowId: Long,
        first: () -> Any,
        second: () -> Any,
        beforeCommit: (Connection) -> Unit = {},
        table: String = "settlement",
    ): Pair<Result<Any>, Result<Any>> {
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                dataSource.connection.use { connection ->
                    connection.autoCommit = false
                    connection.createStatement().use { it.execute("SELECT id FROM $table WHERE id = $rowId FOR UPDATE") }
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
                "preparation_lock_owner_trip_member_id, preparation_lock_token, preparation_lock_expires_at, deleted_at, " +
                "created_at, updated_at FROM settlement WHERE id = ?",
            settlementId,
        )

    /** [settlementId]의 포함 지출 연결을 지출 ID 오름차순으로 읽습니다. 한 줄은 지출 ID, 여행 ID, 생성 시각, 수정 시각입니다. */
    private fun findSettlementExpenses(settlementId: Long): List<List<Any?>> =
        jdbc.query(
            "SELECT expense_id, trip_id, created_at, updated_at FROM settlement_expense WHERE settlement_id = ? ORDER BY expense_id",
            { rs, _ -> listOf(rs.getLong(1), rs.getLong(2), rs.getTimestamp(3), rs.getTimestamp(4)) },
            settlementId,
        )

    /** [table]에서 정산서에 보여 주는 지출 값을 읽습니다. */
    private fun findExpenseValues(
        table: String,
        idColumn: String,
        expenseId: Long,
    ): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT name, paid_date, payment_method::text AS payment_method, payer_trip_member_id, currency, amount, exchange_rate, " +
                "krw_amount FROM $table WHERE $idColumn = ?",
            expenseId,
        )

    private fun findShares(
        sql: String,
        expenseId: Long,
    ): Set<Map<String, Any?>> = jdbc.queryForList(sql, expenseId).toSet()

    /** [settlementId]의 송금 관계를 저장한 순서로 읽습니다. 한 줄은 여행 ID, 송금인, 수령인, 통화, 최소 단위 금액, 수령 확인 시각입니다. */
    private fun findTransfers(settlementId: Long): List<List<Any?>> =
        jdbc.query(
            "SELECT trip_id, sender_trip_member_id, receiver_trip_member_id, currency, amount, received_at " +
                "FROM transfer WHERE settlement_id = ? ORDER BY id",
            { rs, _ -> listOf(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4), rs.getLong(5), rs.getTimestamp(6)) },
            settlementId,
        )

    /** 저장한 정산 총액을 (통화, 총액, 지출 건수)로 조회합니다. */
    private fun findSettlementTotals(settlementId: Long): List<List<Any?>> =
        jdbc.query(
            "SELECT currency, amount, expense_count FROM settlement_total WHERE settlement_id = ?",
            { rs, _ -> listOf(rs.getString("currency"), rs.getLong("amount"), rs.getInt("expense_count")) },
            settlementId,
        )

    /** 저장한 참여자별 정산 결과를 (여행 참여자 ID, 통화, 결제액, 부담액)으로 조회합니다. */
    private fun findSettlementBalances(settlementId: Long): List<List<Any?>> =
        jdbc.query(
            "SELECT trip_member_id, currency, paid_amount, share_amount FROM settlement_balance WHERE settlement_id = ?",
            { rs, _ ->
                listOf(rs.getLong("trip_member_id"), rs.getString("currency"), rs.getLong("paid_amount"), rs.getLong("share_amount"))
            },
            settlementId,
        )

    private fun findRecordsDeletedAt(settlementId: Long): Timestamp? =
        jdbc.queryForObject("SELECT records_deleted_at FROM settlement WHERE id = ?", Timestamp::class.java, settlementId)

    /** [settlementId]의 포함 지출 스냅샷에 남은 부담자를 여행 참여자 ID 오름차순으로 읽습니다. */
    private fun findSettlementShareMembers(settlementId: Long): List<Long> =
        jdbc
            .queryForList(
                "SELECT sh.trip_member_id FROM settlement_expense_share sh " +
                    "JOIN settlement_expense se ON se.id = sh.settlement_expense_id " +
                    "WHERE se.settlement_id = ? ORDER BY sh.trip_member_id",
                Long::class.java,
                settlementId,
            ).filterNotNull()

    private fun findTransferIds(settlementId: Long): List<Long> =
        jdbc.queryForList("SELECT id FROM transfer WHERE settlement_id = ? ORDER BY id", Long::class.java, settlementId).filterNotNull()

    private fun findExpenseSettlementId(expenseId: Long): Long? =
        jdbc.queryForObject("SELECT settlement_id FROM expense WHERE id = ?", Long::class.java, expenseId)

    private fun count(
        table: String,
        tripId: Long,
    ): Int = checkNotNull(jdbc.queryForObject("SELECT count(*) FROM $table WHERE trip_id = ?", Int::class.java, tripId))

    /** [settlementMethod]를 주면 그 방식으로 미리본 준비입니다. 원화 통합이면 정산 통화도 KRW로 넣습니다. 수정 시각은 1시간 전으로 둡니다. */
    private fun insertSettlement(
        tripId: Long,
        ownerTripMemberId: Long,
        token: UUID,
        expiresAt: Instant?,
        deleted: Boolean = false,
        status: String = "DRAFT",
        settlementMethod: String? = null,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, status, settlement_method, settlement_currency, preparation_lock_owner_trip_member_id, " +
                    "preparation_lock_token, preparation_lock_expires_at, deleted_at, updated_at) " +
                    "VALUES (?, ?::settlement_status, ?::settlement_method, ?, ?, ?, ?, ?, now() - interval '1 hour') RETURNING id",
                Long::class.java,
                tripId,
                status,
                settlementMethod,
                if (settlementMethod == "SINGLE_CURRENCY") "KRW" else null,
                ownerTripMemberId,
                token,
                expiresAt?.let { Timestamp.from(it) },
                if (deleted) Timestamp.from(Instant.now().minusSeconds(60)) else null,
            ),
        )

    /** 원화 12,000원을 관리자가 결제하고 관리자와 참여자가 6,000원씩 부담한 지출을 [settlementId]가 점유하게 넣습니다. 없으면 점유되지 않은 지출입니다. */
    private fun insertSharedKrwExpense(
        trip: TripFixture,
        settlementId: Long?,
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
     * 환율은 1로 둡니다. 확정이 환율로 다시 환산하지 않고 저장된 원화 금액을 쓰는지 결과로 드러납니다.
     */
    private fun insertExpense(
        tripId: Long,
        settlementId: Long?,
        currency: String,
        amount: Long,
        krwAmount: Long,
        payerTripMemberId: Long,
        shares: List<Share>,
    ): Long {
        val expenseId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, " +
                        "currency, paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, " +
                        "exchange_rate_source, krw_amount, settlement_id, created_at, updated_at) " +
                        "VALUES (?, ?, '식사', 'EQUAL', ?, 0, ?, ?, '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', ?, ?, now(), now()) " +
                        "RETURNING id",
                    Long::class.java,
                    tripId,
                    UUID.randomUUID(),
                    amount,
                    amount,
                    currency,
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
