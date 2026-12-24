package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.SettlementBalance
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.SettlementTotal
import com.ject.module.trip.usecase.DeleteTripUseCase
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

class MySettlementUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var settlementRepository: SettlementRepository

    @Autowired
    private lateinit var listMySettlementsUseCase: ListMySettlementsUseCase

    @Autowired
    private lateinit var getMySettlementStatementUseCase: GetMySettlementStatementUseCase

    @Autowired
    private lateinit var deleteTripUseCase: DeleteTripUseCase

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

        test("관리자에게도 본인이 결제자나 부담자인 발행 정산만 최근 발행 순으로 반환하고 상태로 거른다") {
            // given
            val trip = createTrip()
            val older = insertSettlement(trip, "COMPLETED", "SINGLE_CURRENCY", PUBLISHED_AT)
            // 관리자가 결제하고 혼자 부담해 보내거나 받을 돈이 없는 정산
            includeExpense(trip, older, "KRW", 10000, 10000, payer = trip.adminId, shares = listOf(Share(trip.adminId, 10000)))
            saveResult(
                older,
                "KRW",
                total = 10000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 10000L),
                shared = mapOf(trip.adminId to 10000L),
            )
            val newer = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT.plusSeconds(60))
            includeExpense(trip, newer, "KRW", 20000, 20000, payer = trip.recorderId, shares = listOf(Share(trip.adminId, 20000)))
            saveResult(
                newer,
                "KRW",
                total = 20000,
                expenseCount = 1,
                paid = mapOf(trip.recorderId to 20000L),
                shared = mapOf(trip.adminId to 20000L),
            )
            insertTransfer(trip, newer, sender = trip.adminId, receiver = trip.recorderId, "KRW", 20000, received = true)
            val others = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT.plusSeconds(120))
            includeExpense(trip, others, "KRW", 30000, 30000, payer = trip.recorderId, shares = listOf(Share(trip.guestId, 30000)))
            saveResult(
                others,
                "KRW",
                total = 30000,
                expenseCount = 1,
                paid = mapOf(trip.recorderId to 30000L),
                shared = mapOf(trip.guestId to 30000L),
            )

            // when
            val all = listMySettlementsUseCase.list(trip.adminMemberId, null, 0, 20)
            val completed = listMySettlementsUseCase.list(trip.adminMemberId, SettlementStatus.COMPLETED, 0, 20)
            val secondPage = listMySettlementsUseCase.list(trip.adminMemberId, null, 1, 1)
            val notIncluded =
                shouldThrow<BusinessException> { getMySettlementStatementUseCase.get(trip.adminMemberId, others) }

            // then
            assertSoftly {
                all.items.map { it.summary.settlementId } shouldContainExactly listOf(newer, older)
                all.totalElements shouldBe 2
                all.items.first().tripMemberId shouldBe trip.adminId
                all.items.first().tripName shouldBe "도쿄 여행"
                all.items.map { item -> item.summary.mySendTotals.map { it.currency to it.amount } } shouldContainExactly
                    listOf(listOf(ExpenseCurrency.KRW to BigDecimal("20000")), emptyList())
                completed.items.map { it.summary.settlementId } shouldContainExactly listOf(older)
                secondPage.items.map { it.summary.settlementId } shouldContainExactly listOf(older)
                secondPage.hasNext shouldBe false
                notIncluded.errorCode shouldBe CommonErrorCode.NOT_FOUND
            }
        }

        test("여행 ID를 보내면 그 여행의 본인 포함 정산만 반환하고 상태 필터와 함께 쓸 수 있으며, 참여하지 않은 여행은 빈 목록이다") {
            // given
            val tokyo = createTrip()
            val tokyoCompleted = insertSettlement(tokyo, "COMPLETED", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(tokyo, tokyoCompleted, "KRW", 10000, 10000, payer = tokyo.adminId, shares = listOf(Share(tokyo.adminId, 10000)))
            saveResult(
                tokyoCompleted,
                "KRW",
                total = 10000,
                expenseCount = 1,
                paid = mapOf(tokyo.adminId to 10000L),
                shared = mapOf(tokyo.adminId to 10000L),
            )
            val tokyoInProgress = insertSettlement(tokyo, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT.plusSeconds(60))
            includeExpense(tokyo, tokyoInProgress, "KRW", 20000, 20000, payer = tokyo.adminId, shares = listOf(Share(tokyo.adminId, 20000)))
            saveResult(
                tokyoInProgress,
                "KRW",
                total = 20000,
                expenseCount = 1,
                paid = mapOf(tokyo.adminId to 20000L),
                shared = mapOf(tokyo.adminId to 20000L),
            )
            val osaka = createTrip()
            val osakaTripMemberId = addTripMember(osaka.tripId, tokyo.adminMemberId, "도윤", "MEMBER")
            val osakaSettlement = insertSettlement(osaka, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT.plusSeconds(120))
            includeExpense(
                osaka,
                osakaSettlement,
                "KRW",
                30000,
                30000,
                payer = osakaTripMemberId,
                shares = listOf(Share(osakaTripMemberId, 30000)),
            )
            saveResult(
                osakaSettlement,
                "KRW",
                total = 30000,
                expenseCount = 1,
                paid = mapOf(osakaTripMemberId to 30000L),
                shared = mapOf(osakaTripMemberId to 30000L),
            )
            val strangerTrip = createTrip()
            val strangerSettlement = insertSettlement(strangerTrip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(
                strangerTrip,
                strangerSettlement,
                "KRW",
                40000,
                40000,
                payer = strangerTrip.recorderId,
                shares = listOf(Share(strangerTrip.recorderId, 40000)),
            )
            saveResult(
                strangerSettlement,
                "KRW",
                total = 40000,
                expenseCount = 1,
                paid = mapOf(strangerTrip.recorderId to 40000L),
                shared = mapOf(strangerTrip.recorderId to 40000L),
            )

            // when
            val all = listMySettlementsUseCase.list(tokyo.adminMemberId, null, 0, 20)
            val tokyoOnly = listMySettlementsUseCase.list(tokyo.adminMemberId, null, 0, 20, tokyo.tripId)
            val tokyoCompletedOnly = listMySettlementsUseCase.list(tokyo.adminMemberId, SettlementStatus.COMPLETED, 0, 20, tokyo.tripId)
            val tokyoSecondPage = listMySettlementsUseCase.list(tokyo.adminMemberId, null, 1, 1, tokyo.tripId)
            val notMine = listMySettlementsUseCase.list(tokyo.adminMemberId, null, 0, 20, strangerTrip.tripId)
            val missing = listMySettlementsUseCase.list(tokyo.adminMemberId, null, 0, 20, Long.MAX_VALUE)

            // then
            assertSoftly {
                all.items.map { it.summary.settlementId } shouldContainExactly listOf(osakaSettlement, tokyoInProgress, tokyoCompleted)
                tokyoOnly.items.map { it.summary.settlementId } shouldContainExactly listOf(tokyoInProgress, tokyoCompleted)
                tokyoOnly.totalElements shouldBe 2
                tokyoOnly.items.map { it.tripMemberId }.distinct() shouldContainExactly listOf(tokyo.adminId)
                tokyoCompletedOnly.items.map { it.summary.settlementId } shouldContainExactly listOf(tokyoCompleted)
                tokyoCompletedOnly.totalElements shouldBe 1
                tokyoSecondPage.items.map { it.summary.settlementId } shouldContainExactly listOf(tokyoCompleted)
                tokyoSecondPage.totalElements shouldBe 2
                notMine.items shouldBe emptyList()
                notMine.totalElements shouldBe 0
                missing.items shouldBe emptyList()
                missing.totalElements shouldBe 0
            }
        }

        test("여행을 나간 회원도 본인 정산서를 조회하며 본인의 표시 이름은 나간 회원 N이고, 발행 전 준비와 여행에 없는 회원의 요청은 404다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(trip, settlementId, "KRW", 30000, 30000, payer = trip.adminId, shares = listOf(Share(trip.recorderId, 30000)))
            saveResult(
                settlementId,
                "KRW",
                total = 30000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 30000L),
                shared = mapOf(trip.recorderId to 30000L),
            )
            val draftId = insertSettlement(trip, "DRAFT", null, null)
            jdbc.update("UPDATE trip_member SET status = 'LEFT', left_at = now() WHERE id = ?", trip.recorderId)
            val stranger = createMember()

            // when
            val list = listMySettlementsUseCase.list(trip.recorderMemberId, null, 0, 20)
            val statement = getMySettlementStatementUseCase.get(trip.recorderMemberId, settlementId)
            val errors =
                listOf(
                    shouldThrow<BusinessException> { getMySettlementStatementUseCase.get(trip.recorderMemberId, draftId) },
                    shouldThrow<BusinessException> { getMySettlementStatementUseCase.get(stranger, settlementId) },
                ).map { it.errorCode }

            // then
            assertSoftly {
                list.items.map { it.summary.settlementId } shouldContainExactly listOf(settlementId)
                statement.tripMemberId shouldBe trip.recorderId
                statement.participants.map { it.tripMemberId to it.tripNickname } shouldContainExactly
                    listOf(trip.adminId to "민지", trip.recorderId to "나간 회원 1")
                errors shouldBe List(2) { CommonErrorCode.NOT_FOUND }
                listMySettlementsUseCase.list(stranger, null, 0, 20).totalElements shouldBe 0
            }
        }

        test("나간 여행과 삭제된 여행은 정산서가 있는 여행만 두 조건이 맞은 순서대로 따로 번호를 붙이고 필터와 관계없이 같은 번호다") {
            // given
            val active = createTrip()
            val tokyo = createTrip()
            val osaka = createTrip()
            val paris = createTrip()
            val berlin = createTrip()
            val memberId = active.recorderMemberId
            val tokyoMemberId = addTripMember(tokyo.tripId, memberId, "도윤", "MEMBER")
            val osakaMemberId = addTripMember(osaka.tripId, memberId, "도윤", "MEMBER")
            val parisMemberId = addTripMember(paris.tripId, memberId, "도윤", "MEMBER")
            val berlinMemberId = addTripMember(berlin.tripId, memberId, "도윤", "MEMBER")
            val activeSettlement = insertSettlement(active, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
            includeExpense(active, activeSettlement, "KRW", 10000, 10000, active.adminId, listOf(Share(active.recorderId, 10000)))
            saveResult(
                activeSettlement,
                "KRW",
                total = 10000,
                expenseCount = 1,
                paid = mapOf(active.adminId to 10000L),
                shared = mapOf(active.recorderId to 10000L),
            )
            val tokyoSettlement = insertSettlement(tokyo, "COMPLETED", "SINGLE_CURRENCY", PUBLISHED_AT.plusSeconds(60))
            includeExpense(tokyo, tokyoSettlement, "KRW", 20000, 20000, tokyo.adminId, listOf(Share(tokyoMemberId, 20000)))
            saveResult(
                tokyoSettlement,
                "KRW",
                total = 20000,
                expenseCount = 1,
                paid = mapOf(tokyo.adminId to 20000L),
                shared = mapOf(tokyoMemberId to 20000L),
            )
            val parisSettlement = insertSettlement(paris, "CANCELED", "SINGLE_CURRENCY", PUBLISHED_AT.plusSeconds(120))
            includeExpense(paris, parisSettlement, "KRW", 30000, 30000, paris.adminId, listOf(Share(parisMemberId, 30000)))
            saveResult(
                parisSettlement,
                "KRW",
                total = 30000,
                expenseCount = 1,
                paid = mapOf(paris.adminId to 30000L),
                shared = mapOf(parisMemberId to 30000L),
            )
            // 오사카는 나간 뒤에 첫 정산서가 생깁니다.
            val osakaSettlement = insertSettlement(osaka, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT.plusSeconds(3 * HOUR))
            includeExpense(osaka, osakaSettlement, "KRW", 40000, 40000, osaka.adminId, listOf(Share(osakaMemberId, 40000)))
            saveResult(
                osakaSettlement,
                "KRW",
                total = 40000,
                expenseCount = 1,
                paid = mapOf(osaka.adminId to 40000L),
                shared = mapOf(osakaMemberId to 40000L),
            )
            // 베를린은 가장 먼저 나갔지만 내가 포함된 정산서가 없어 번호를 세지 않습니다.
            leave(berlinMemberId, PUBLISHED_AT.plusSeconds(600))
            leave(osakaMemberId, PUBLISHED_AT.plusSeconds(1 * HOUR))
            leave(tokyoMemberId, PUBLISHED_AT.plusSeconds(2 * HOUR))
            deleteTrip(paris.tripId, PUBLISHED_AT.plusSeconds(4 * HOUR))
            // 먼저 나간 도쿄가 나중에 삭제돼도 나간 여행방입니다.
            deleteTrip(tokyo.tripId, PUBLISHED_AT.plusSeconds(5 * HOUR))

            // when
            val all = listMySettlementsUseCase.list(memberId, null, 0, 20)
            val osakaOnly = listMySettlementsUseCase.list(memberId, null, 0, 20, osaka.tripId)
            val canceledOnly = listMySettlementsUseCase.list(memberId, SettlementStatus.CANCELED, 0, 20)
            val tokyoStatement = getMySettlementStatementUseCase.get(memberId, tokyoSettlement)
            val activeStatement = getMySettlementStatementUseCase.get(memberId, activeSettlement)

            // then
            assertSoftly {
                all.items.map { it.summary.settlementId to it.tripName } shouldContainExactly
                    listOf(
                        osakaSettlement to "나간 여행방 2",
                        parisSettlement to "삭제된 여행방 1",
                        tokyoSettlement to "나간 여행방 1",
                        activeSettlement to "도쿄 여행",
                    )
                osakaOnly.items.single().tripName shouldBe "나간 여행방 2"
                canceledOnly.items.single().tripName shouldBe "삭제된 여행방 1"
                tokyoStatement.tripName shouldBe "나간 여행방 1"
                activeStatement.tripName shouldBe "도쿄 여행"
                // 여행에 남은 사람에게는 원래 이름입니다.
                listMySettlementsUseCase
                    .list(osaka.adminMemberId, null, 0, 20)
                    .items
                    .single()
                    .tripName shouldBe "도쿄 여행"
            }
        }

        test("취소된 정산만 남은 여행을 삭제해도 기록이 남고 내 정산 목록과 상세에서 조회된다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip, "CANCELED", "SINGLE_CURRENCY", PUBLISHED_AT)
            val expenseId =
                includeExpense(
                    trip,
                    settlementId,
                    "KRW",
                    30000,
                    30000,
                    payer = trip.adminId,
                    shares = listOf(Share(trip.recorderId, 30000)),
                )
            saveResult(
                settlementId,
                "KRW",
                total = 30000,
                expenseCount = 1,
                paid = mapOf(trip.adminId to 30000L),
                shared = mapOf(trip.recorderId to 30000L),
            )
            insertTransfer(trip, settlementId, sender = trip.recorderId, receiver = trip.adminId, "KRW", 30000, received = false)
            jdbc.update("UPDATE expense SET settlement_id = NULL, deleted_at = now() WHERE id = ?", expenseId)
            val before = getMySettlementStatementUseCase.get(trip.recorderMemberId, settlementId)

            // when
            deleteTripUseCase.delete(trip.adminMemberId, trip.tripId)
            val list = listMySettlementsUseCase.list(trip.recorderMemberId, SettlementStatus.CANCELED, 0, 20)
            val after = getMySettlementStatementUseCase.get(trip.recorderMemberId, settlementId)
            val adminList = listMySettlementsUseCase.list(trip.adminMemberId, null, 0, 20)

            // then
            assertSoftly {
                list.items.map { it.summary.settlementId } shouldContainExactly listOf(settlementId)
                list.items.single().tripName shouldBe "삭제된 여행방 1"
                // 직접 삭제한 관리자에게도 삭제된 여행방입니다.
                adminList.items.single().tripName shouldBe "삭제된 여행방 1"
                before.tripName shouldBe "도쿄 여행"
                after shouldBe before.copy(tripName = "삭제된 여행방 1")
                after.transfers.size shouldBe 1
                after.expenses.size shouldBe 1
            }
        }
    }

    private fun leave(
        tripMemberId: Long,
        leftAt: Instant,
    ) {
        jdbc.update("UPDATE trip_member SET status = 'LEFT', left_at = ? WHERE id = ?", Timestamp.from(leftAt), tripMemberId)
    }

    private fun deleteTrip(
        tripId: Long,
        deletedAt: Instant,
    ) {
        jdbc.update("UPDATE trip SET deleted_at = ? WHERE id = ?", Timestamp.from(deletedAt), tripId)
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

    /** [withdrawnAt]에 탈퇴한 회원을 넣고 여행 참여자를 탈퇴 회원으로 둡니다. */
    private fun addWithdrawnMember(
        trip: TripFixture,
        tripNickname: String,
        withdrawnAt: Instant,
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
        return addTripMember(trip.tripId, memberId, tripNickname, "WITHDRAWN")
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
        private const val HOUR = 3600L
    }
}
