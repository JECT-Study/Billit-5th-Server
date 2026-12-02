package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseEditLockResult
import com.ject.module.expense.domain.ExpenseErrorCode
import com.ject.module.expense.usecase.AcquireExpenseEditLockUseCase
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementPreparationResult
import com.ject.module.settlement.domain.StartSettlementPreparationCommand
import com.ject.module.trip.domain.TripRepository
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource

class StartSettlementPreparationUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var startSettlementPreparationUseCase: StartSettlementPreparationUseCase

    @Autowired
    private lateinit var acquireExpenseEditLockUseCase: AcquireExpenseEditLockUseCase

    @MockitoSpyBean
    private lateinit var tripRepository: TripRepository

    @Autowired
    private lateinit var dataSource: DataSource

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id -> jdbc.update("DELETE FROM member WHERE id = ?", id) }
            memberIds.clear()
        }

        test("관리자가 지출을 고르면 방식과 발행 시각이 없는 DRAFT를 10분 뒤(초 단위로 내림) 만료로 저장하고 중복을 뺀 지출 전체를 점유한다") {
            // given
            val trip = createTrip()
            val first = insertExpense(trip)
            val second = insertExpense(trip)
            val updatedAt = findExpense(first)["updated_at"]
            val before = Instant.now()

            // when
            val preparation =
                startSettlementPreparationUseCase.start(
                    trip.adminMemberId,
                    trip.tripId,
                    explicit(listOf(second, first, second)),
                )

            // then
            val after = Instant.now()
            assertSoftly {
                preparation.expenseIds shouldBe listOf(first, second)
                preparation.expiresAt shouldBe preparation.expiresAt.truncatedTo(ChronoUnit.SECONDS)
                preparation.expiresAt shouldBeGreaterThan before.plus(SettlementPreparationResult.DURATION).minusSeconds(1)
                preparation.expiresAt shouldBeLessThanOrEqualTo after.plus(SettlementPreparationResult.DURATION)
                findSettlement(preparation.settlementId) shouldBe
                    mapOf(
                        "trip_id" to trip.tripId,
                        "status" to "DRAFT",
                        "settlement_method" to null,
                        "created_at" to null,
                        "deleted_at" to null,
                        "preparation_lock_owner_trip_member_id" to trip.adminId,
                        "preparation_lock_token" to preparation.lockToken,
                        "preparation_lock_expires_at" to Timestamp.from(preparation.expiresAt),
                    )
                findExpense(first)["settlement_id"] shouldBe preparation.settlementId
                findExpense(second)["settlement_id"] shouldBe preparation.settlementId
                findExpense(first)["updated_at"] shouldBe updatedAt
            }
        }

        test("만료된 수정 잠금이 있는 지출은 잠금을 비우고 점유한다") {
            // given
            val trip = createTrip()
            val expenseId = insertExpense(trip, lock = Lock(trip.recorderId, UUID.randomUUID(), Instant.now().minusSeconds(1)))
            val updatedAt = findExpense(expenseId)["updated_at"]

            // when
            val preparation = startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(listOf(expenseId)))

            // then
            findExpense(expenseId) shouldBe
                mapOf(
                    "settlement_id" to preparation.settlementId,
                    "edit_lock_owner_trip_member_id" to null,
                    "edit_lock_token" to null,
                    "updated_at" to updatedAt,
                )
        }

        test("고른 지출 중 하나에 다른 회원의 유효한 수정 잠금이 있으면 409로 거절하고 DRAFT와 다른 지출의 점유를 롤백하며 그 잠금을 유지한다") {
            // given
            val trip = createTrip()
            val first = insertExpense(trip)
            val lockToken = UUID.randomUUID()
            val locked = insertExpense(trip, lock = Lock(trip.recorderId, lockToken, Instant.now().plusSeconds(60)))
            val third = insertExpense(trip)

            // when
            val failure =
                shouldThrow<BusinessException> {
                    startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(listOf(first, locked, third)))
                }

            // then
            assertSoftly {
                failure.errorCode shouldBe SettlementErrorCode.EXPENSE_UNAVAILABLE
                countSettlements(trip.tripId) shouldBe 0
                findExpense(first)["settlement_id"] shouldBe null
                findExpense(third)["settlement_id"] shouldBe null
                findExpense(locked)["edit_lock_owner_trip_member_id"] shouldBe trip.recorderId
                findExpense(locked)["edit_lock_token"] shouldBe lockToken
            }
        }

        test("다른 정산에 포함됐거나 삭제됐거나 다른 여행의 지출이거나 없는 지출이 있으면 409로 거절한다") {
            // given
            val trip = createTrip()
            val otherTrip = createTrip()
            val available = insertExpense(trip)
            val cases =
                mapOf(
                    "다른 정산에 포함" to insertExpense(trip, settlementId = insertSettlement(trip.tripId)),
                    "삭제됨" to insertExpense(trip, deleted = true),
                    "다른 여행의 지출" to insertExpense(otherTrip),
                    "없는 지출" to Long.MAX_VALUE,
                )

            // when
            val failures =
                cases.mapValues { (_, expenseId) ->
                    shouldThrow<BusinessException> {
                        startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(listOf(available, expenseId)))
                    }.errorCode
                }

            // then
            assertSoftly {
                failures shouldBe cases.mapValues { SettlementErrorCode.EXPENSE_UNAVAILABLE }
                findExpense(available)["settlement_id"] shouldBe null
                countSettlements(trip.tripId) shouldBe 0
            }
        }

        test("중복을 뺀 지출이 512개이면 시작하고, 513개이거나 없으면 400으로 거절한다") {
            // given
            val trip = createTrip()
            val maxIds = insertExpenses(trip, SettlementPreparationResult.MAX_EXPENSE_COUNT)
            val overIds = maxIds + (Long.MAX_VALUE - 1)

            // when
            val overFailure =
                shouldThrow<BusinessException> {
                    startSettlementPreparationUseCase.start(
                        trip.adminMemberId,
                        trip.tripId,
                        explicit(overIds),
                    )
                }
            val emptyFailure =
                shouldThrow<BusinessException> {
                    startSettlementPreparationUseCase.start(
                        trip.adminMemberId,
                        trip.tripId,
                        explicit(emptyList()),
                    )
                }
            val preparation = startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(maxIds + maxIds.first()))

            // then
            assertSoftly {
                overFailure.errorCode shouldBe CommonErrorCode.INVALID_REQUEST
                emptyFailure.errorCode shouldBe CommonErrorCode.INVALID_REQUEST
                preparation.expenseIds.size shouldBe SettlementPreparationResult.MAX_EXPENSE_COUNT
                jdbc.queryForObject(
                    "SELECT count(*) FROM expense WHERE settlement_id = ?",
                    Long::class.java,
                    preparation.settlementId,
                ) shouldBe SettlementPreparationResult.MAX_EXPENSE_COUNT.toLong()
            }
        }

        test("전체 선택은 페이지와 관계없이 기간 안의 정산되지 않은 지출 전체에서 제외 ID를 빼고 점유한다") {
            // given
            val trip = createTrip()
            val otherTrip = createTrip()
            val firstDay = insertExpense(trip, paidDate = "2026-11-05")
            val lastDay = insertExpense(trip, paidDate = "2026-11-07")
            val excluded = insertExpense(trip, paidDate = "2026-11-06")
            val bulk = insertExpenses(trip, 21)
            val outOfRange = listOf(insertExpense(trip, paidDate = "2026-11-04"), insertExpense(trip, paidDate = "2026-11-08"))
            val otherSettlementId = insertSettlement(trip.tripId)
            val settled = insertExpense(trip, settlementId = otherSettlementId)
            val deleted = insertExpense(trip, deleted = true)
            val otherTripExpense = insertExpense(otherTrip)
            val command =
                StartSettlementPreparationCommand.Filter(
                    fromDate = LocalDate.parse("2026-11-05"),
                    toDate = LocalDate.parse("2026-11-07"),
                    excludedExpenseIds = listOf(excluded, otherTripExpense, Long.MAX_VALUE),
                )

            // when
            val preparation = startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, command)

            // then
            assertSoftly {
                preparation.expenseIds shouldBe (bulk + firstDay + lastDay).sorted()
                jdbc.queryForList(
                    "SELECT id FROM expense WHERE settlement_id = ? ORDER BY id",
                    Long::class.java,
                    preparation.settlementId,
                ) shouldBe preparation.expenseIds
                (outOfRange + excluded + deleted).map { findExpense(it)["settlement_id"] } shouldBe listOf(null, null, null, null)
                findExpense(settled)["settlement_id"] shouldBe otherSettlementId
                findExpense(otherTripExpense)["settlement_id"] shouldBe null
            }
        }

        test("전체 선택은 수정 중인 지출을 대상에서 빼고, 만료된 수정 잠금이 있는 지출은 잠금을 비우고 점유한다") {
            // given
            val trip = createTrip()
            val available = insertExpense(trip)
            val editing = insertExpense(trip, lock = Lock(trip.recorderId, UUID.randomUUID(), Instant.now().plusSeconds(60)))
            val expiredLock = insertExpense(trip, lock = Lock(trip.recorderId, UUID.randomUUID(), Instant.now().minusSeconds(1)))

            // when
            val preparation =
                startSettlementPreparationUseCase.start(
                    trip.adminMemberId,
                    trip.tripId,
                    StartSettlementPreparationCommand.Filter(null, null, emptyList()),
                )

            // then
            assertSoftly {
                preparation.expenseIds shouldBe listOf(available, expiredLock).sorted()
                findExpense(expiredLock)["settlement_id"] shouldBe preparation.settlementId
                findExpense(expiredLock)["edit_lock_token"] shouldBe null
                findExpense(editing)["settlement_id"] shouldBe null
                (findExpense(editing)["edit_lock_token"] != null) shouldBe true
            }
        }

        test("전체 선택 대상이 513개이면 400으로 거절하고 정산을 만들지 않는다") {
            // given
            val trip = createTrip()
            insertExpenses(trip, SettlementPreparationResult.MAX_EXPENSE_COUNT + 1)

            // when
            val failure =
                shouldThrow<BusinessException> {
                    startSettlementPreparationUseCase.start(
                        trip.adminMemberId,
                        trip.tripId,
                        StartSettlementPreparationCommand.Filter(null, null, emptyList()),
                    )
                }

            // then
            assertSoftly {
                failure.errorCode shouldBe CommonErrorCode.INVALID_REQUEST
                countSettlements(trip.tripId) shouldBe 0
                jdbc.queryForObject(
                    "SELECT count(*) FROM expense WHERE trip_id = ? AND settlement_id IS NOT NULL",
                    Long::class.java,
                    trip.tripId,
                ) shouldBe 0L
            }
        }

        test("전체 선택 대상이 없거나 시작일이 종료일보다 뒤면 400으로 거절한다") {
            // given
            val trip = createTrip()
            val available = insertExpense(trip, paidDate = "2026-11-05")
            val locked =
                insertExpense(trip, lock = Lock(trip.recorderId, UUID.randomUUID(), Instant.now().plusSeconds(60)), paidDate = "2026-11-06")
            val day = { date: String -> LocalDate.parse(date) }

            // when
            val failures =
                mapOf(
                    "수정 중인 지출만 남음" to StartSettlementPreparationCommand.Filter(null, null, listOf(available)),
                    "모두 제외" to StartSettlementPreparationCommand.Filter(null, null, listOf(available, locked)),
                    "기간 안의 지출 없음" to StartSettlementPreparationCommand.Filter(day("2026-11-10"), null, emptyList()),
                    "시작일이 종료일보다 뒤" to StartSettlementPreparationCommand.Filter(day("2026-11-06"), day("2026-11-05"), emptyList()),
                ).mapValues { (_, command) ->
                    shouldThrow<BusinessException> {
                        startSettlementPreparationUseCase.start(
                            trip.adminMemberId,
                            trip.tripId,
                            command,
                        )
                    }.errorCode
                }

            // then
            assertSoftly {
                failures shouldBe
                    mapOf(
                        "수정 중인 지출만 남음" to CommonErrorCode.INVALID_REQUEST,
                        "모두 제외" to CommonErrorCode.INVALID_REQUEST,
                        "기간 안의 지출 없음" to CommonErrorCode.INVALID_REQUEST,
                        "시작일이 종료일보다 뒤" to CommonErrorCode.INVALID_REQUEST,
                    )
                findExpense(available)["settlement_id"] shouldBe null
                countSettlements(trip.tripId) shouldBe 0
            }
        }

        test("여행이 없으면 404, 관리자가 아니거나 나간 회원이거나 확정 전 여행이면 403으로 거절하고 점유하지 않는다") {
            // given
            val trip = createTrip()
            val unconfirmed = createTrip(status = "UNCONFIRMED")
            val leftMemberId = createMember()
            addTripMember(trip.tripId, leftMemberId, "하준", "MEMBER", "LEFT")
            val expenseId = insertExpense(trip)

            // when
            val failures =
                mapOf(
                    "없는 여행" to (trip.adminMemberId to Long.MAX_VALUE),
                    "관리자가 아닌 참여자" to (trip.recorderMemberId to trip.tripId),
                    "나간 회원" to (leftMemberId to trip.tripId),
                    "다른 여행의 관리자" to (unconfirmed.adminMemberId to trip.tripId),
                    "확정 전 여행" to (unconfirmed.adminMemberId to unconfirmed.tripId),
                ).mapValues { (_, request) ->
                    shouldThrow<BusinessException> {
                        startSettlementPreparationUseCase.start(request.first, request.second, explicit(listOf(expenseId)))
                    }.errorCode
                }

            // then
            assertSoftly {
                failures shouldBe
                    mapOf(
                        "없는 여행" to CommonErrorCode.NOT_FOUND,
                        "관리자가 아닌 참여자" to CommonErrorCode.FORBIDDEN,
                        "나간 회원" to CommonErrorCode.FORBIDDEN,
                        "다른 여행의 관리자" to CommonErrorCode.FORBIDDEN,
                        "확정 전 여행" to CommonErrorCode.FORBIDDEN,
                    )
                findExpense(expenseId)["settlement_id"] shouldBe null
            }
        }

        test("같은 지출에 수정 잠금과 정산 준비를 동시에 요청하면 둘 중 하나만 점유를 기록한다") {
            // given
            val trip = createTrip()
            val expenseId = insertExpense(trip)
            awaitBothAfterParticipantLookup(trip.tripId)
            val executor = Executors.newFixedThreadPool(2)

            // when
            val outcomes =
                try {
                    listOf(
                        executor.submit<Any> {
                            startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(listOf(expenseId)))
                        },
                        executor.submit<Any> { acquireExpenseEditLockUseCase.acquire(trip.recorderMemberId, trip.tripId, expenseId) },
                    ).map { outcome(it) }
                } finally {
                    executor.shutdownNow()
                }

            // then
            val expense = findExpense(expenseId)
            assertSoftly {
                outcomes.count { it.isSuccess } shouldBe 1
                if (outcomes.first().isSuccess) {
                    expense["edit_lock_token"] shouldBe null
                    (expense["settlement_id"] != null) shouldBe true
                } else {
                    expense["settlement_id"] shouldBe null
                    (expense["edit_lock_token"] != null) shouldBe true
                    countSettlements(trip.tripId) shouldBe 0
                }
            }
        }

        test("겹치는 지출로 정산 준비를 동시에 시작하면 교착 상태 없이 하나만 성공하고 다른 요청은 409를 받는다") {
            // given
            val trip = createTrip()
            val expenseIds = insertExpenses(trip, 20)
            awaitBothAfterParticipantLookup(trip.tripId)
            val executor = Executors.newFixedThreadPool(2)

            // when
            val outcomes =
                try {
                    listOf(expenseIds, expenseIds)
                        .map { ids ->
                            executor.submit<Any> { startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(ids)) }
                        }.map { outcome(it) }
                } finally {
                    executor.shutdownNow()
                }

            // then
            val winner = outcomes.firstNotNullOf { it.getOrNull() as? SettlementPreparationResult }
            assertSoftly {
                outcomes.mapNotNull { (it.exceptionOrNull() as? BusinessException)?.errorCode } shouldBe
                    listOf(SettlementErrorCode.EXPENSE_UNAVAILABLE)
                countSettlements(trip.tripId) shouldBe 1
                jdbc
                    .queryForList("SELECT DISTINCT settlement_id FROM expense WHERE trip_id = ?", Long::class.java, trip.tripId)
                    .single() shouldBe winner.settlementId
            }
        }

        test("만료된 준비가 점유한 지출을 고르면 그 준비의 점유를 모두 풀고 논리 삭제한 뒤 새 준비가 점유한다") {
            // given
            val trip = createTrip()
            val expiredId = insertPreparation(trip, Instant.now().minusSeconds(1))
            val selected = insertExpense(trip, settlementId = expiredId)
            val notSelected = insertExpense(trip, settlementId = expiredId)

            // when
            val preparation = startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(listOf(selected)))

            // then
            assertSoftly {
                findExpense(selected)["settlement_id"] shouldBe preparation.settlementId
                findExpense(notSelected)["settlement_id"] shouldBe null
                findPreparationState(expiredId)["status"] shouldBe "DRAFT"
                (findPreparationState(expiredId)["deleted_at"] != null) shouldBe true
            }
        }

        test("전체 선택은 만료된 준비가 점유한 지출도 대상에 넣는다") {
            // given
            val trip = createTrip()
            val available = insertExpense(trip)
            val heldByExpired = insertExpense(trip, settlementId = insertPreparation(trip, Instant.now().minusSeconds(1)))

            // when
            val preparation =
                startSettlementPreparationUseCase.start(
                    trip.adminMemberId,
                    trip.tripId,
                    StartSettlementPreparationCommand.Filter(null, null, emptyList()),
                )

            // then
            preparation.expenseIds shouldBe listOf(available, heldByExpired)
        }

        test("만료되지 않은 준비나 발행된 정산이 점유한 지출이면 정리하지 않고 409로 거절한다") {
            // given
            val trip = createTrip()
            val cases =
                mapOf(
                    "만료되지 않은 준비" to insertPreparation(trip, Instant.now().plusSeconds(60)),
                    "만료 시각이 지난 발행 정산" to insertPreparation(trip, Instant.now().minusSeconds(1), status = "IN_PROGRESS"),
                )
            val expenseIds = cases.mapValues { (_, settlementId) -> insertExpense(trip, settlementId = settlementId) }

            // when
            val failures =
                expenseIds.mapValues { (_, expenseId) ->
                    shouldThrow<BusinessException> {
                        startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(listOf(expenseId)))
                    }.errorCode
                }

            // then
            assertSoftly {
                failures shouldBe cases.mapValues { SettlementErrorCode.EXPENSE_UNAVAILABLE }
                expenseIds.mapValues { (_, id) -> findExpense(id)["settlement_id"] } shouldBe cases
                cases.values.map { findPreparationState(it)["deleted_at"] } shouldBe listOf(null, null)
            }
        }

        test("만료 정리가 정산 행 잠금을 기다리는 동안 다른 요청이 그 준비를 연장하면 정리하지 않고 409로 거절한다") {
            // given
            val trip = createTrip()
            val settlementId = insertPreparation(trip, Instant.now().minusSeconds(1))
            val expenseId = insertExpense(trip, settlementId = settlementId)

            // when
            val failure =
                whileSettlementLocked(
                    settlementId,
                    "UPDATE settlement SET preparation_lock_expires_at = now() + interval '5 minutes' WHERE id = $settlementId",
                ) { startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(listOf(expenseId))) }
                    .exceptionOrNull() as BusinessException

            // then
            assertSoftly {
                failure.errorCode shouldBe SettlementErrorCode.EXPENSE_UNAVAILABLE
                findExpense(expenseId)["settlement_id"] shouldBe settlementId
                findPreparationState(settlementId)["deleted_at"] shouldBe null
                countSettlements(trip.tripId) shouldBe 1
            }
        }

        test("만료된 준비가 점유한 지출에 정산 준비가 먼저 정산 행을 잠그면 정산 준비가 점유하고 수정 잠금은 409를 받는다") {
            // given
            val trip = createTrip()
            val expiredId = insertPreparation(trip, Instant.now().minusSeconds(1))
            val expenseId = insertExpense(trip, settlementId = expiredId)

            // when
            val (preparation, lock) =
                inLockQueueOrder(
                    expiredId,
                    { startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(listOf(expenseId))) },
                    { acquireExpenseEditLockUseCase.acquire(trip.recorderMemberId, trip.tripId, expenseId) },
                )

            // then
            assertSoftly {
                findExpense(expenseId)["settlement_id"] shouldBe (preparation.getOrThrow() as SettlementPreparationResult).settlementId
                findExpense(expenseId)["edit_lock_token"] shouldBe null
                (lock.exceptionOrNull() as BusinessException).errorCode shouldBe ExpenseErrorCode.SETTLEMENT_LOCKED
                (findPreparationState(expiredId)["deleted_at"] != null) shouldBe true
            }
        }

        test("만료된 준비가 점유한 지출에 수정 잠금이 먼저 정산 행을 잠그면 수정 잠금이 걸리고 정산 준비는 409를 받는다") {
            // given
            val trip = createTrip()
            val expiredId = insertPreparation(trip, Instant.now().minusSeconds(1))
            val expenseId = insertExpense(trip, settlementId = expiredId)

            // when
            val (lock, preparation) =
                inLockQueueOrder(
                    expiredId,
                    { acquireExpenseEditLockUseCase.acquire(trip.recorderMemberId, trip.tripId, expenseId) },
                    { startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(listOf(expenseId))) },
                )

            // then
            assertSoftly {
                findExpense(expenseId)["edit_lock_token"] shouldBe (lock.getOrThrow() as ExpenseEditLockResult).lockToken
                findExpense(expenseId)["settlement_id"] shouldBe null
                (preparation.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.EXPENSE_UNAVAILABLE
                (findPreparationState(expiredId)["deleted_at"] != null) shouldBe true
                countSettlements(trip.tripId) shouldBe 1
            }
        }
    }

    private fun explicit(expenseIds: List<Long>): StartSettlementPreparationCommand = StartSettlementPreparationCommand.Explicit(expenseIds)

    /**
     * 다른 트랜잭션에서 [settlementId] 행을 잠근 채 [first]가 그 잠금을 기다리게 한 뒤 [second]도 기다리게 하고, 아무것도 바꾸지 않고 커밋합니다.
     * PostgreSQL은 같은 행을 기다린 순서대로 잠금을 넘기므로 [first]가 먼저 정리와 획득을 마칩니다.
     */
    private fun inLockQueueOrder(
        settlementId: Long,
        first: () -> Any,
        second: () -> Any,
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
                    connection.commit()
                    firstFuture to secondFuture
                }
            return outcome(futures.first) to outcome(futures.second)
        } finally {
            executor.shutdownNow()
        }
    }

    /** 두 요청이 모두 권한 확인을 마친 뒤에 점유 UPDATE를 실행하도록 첫 참여자 조회 두 번을 맞춥니다. */
    private fun awaitBothAfterParticipantLookup(tripId: Long) {
        val barrier = CyclicBarrier(2)
        val lookups = AtomicInteger()
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            if (lookups.incrementAndGet() <= 2) {
                barrier.await(10, TimeUnit.SECONDS)
            }
            result
        }.`when`(tripRepository).findParticipants(tripId)
    }

    private fun outcome(future: Future<Any>): Result<Any> =
        try {
            Result.success(future.get(20, TimeUnit.SECONDS))
        } catch (exception: ExecutionException) {
            Result.failure(exception.cause ?: exception)
        }

    /**
     * 다른 트랜잭션에서 정산 행을 잠근 채 [action]을 실행하고, [action]이 그 잠금을 기다리기 시작하면 [sql]을 실행해 커밋한 뒤 [action]의 결과를 반환합니다.
     */
    private fun whileSettlementLocked(
        settlementId: Long,
        sql: String,
        action: () -> Any,
    ): Result<Any> {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future =
                dataSource.connection.use { connection ->
                    connection.autoCommit = false
                    connection.createStatement().use { it.execute("SELECT id FROM settlement WHERE id = $settlementId FOR UPDATE") }
                    val future = executor.submit(Callable { action() })
                    awaitLockWaiters(connection)
                    connection.createStatement().use { it.executeUpdate(sql) }
                    connection.commit()
                    future
                }
            return outcome(future)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun findPreparationState(settlementId: Long): Map<String, Any?> =
        jdbc.queryForMap("SELECT status::text AS status, deleted_at FROM settlement WHERE id = ?", settlementId)

    /** [TripFixture.adminId]가 시작한 정산 준비 행을 바로 넣습니다. */
    private fun insertPreparation(
        trip: TripFixture,
        expiresAt: Instant,
        status: String = "DRAFT",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, status, preparation_lock_owner_trip_member_id, preparation_lock_token, " +
                    "preparation_lock_expires_at, updated_at) VALUES (?, ?::settlement_status, ?, ?, ?, now()) RETURNING id",
                Long::class.java,
                trip.tripId,
                status,
                trip.adminId,
                UUID.randomUUID(),
                Timestamp.from(expiresAt),
            ),
        )

    private fun findSettlement(settlementId: Long): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT trip_id, status::text AS status, settlement_method::text AS settlement_method, created_at, deleted_at, " +
                "preparation_lock_owner_trip_member_id, preparation_lock_token, preparation_lock_expires_at FROM settlement WHERE id = ?",
            settlementId,
        )

    /** 준비가 만든 정산 행 수입니다. 테스트가 직접 넣은 정산 행은 잠금 토큰이 없어 세지 않습니다. */
    private fun countSettlements(tripId: Long): Long =
        checkNotNull(
            jdbc.queryForObject(
                "SELECT count(*) FROM settlement WHERE trip_id = ? AND preparation_lock_token IS NOT NULL",
                Long::class.java,
                tripId,
            ),
        )

    private fun findExpense(expenseId: Long): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT settlement_id, edit_lock_owner_trip_member_id, edit_lock_token, updated_at FROM expense WHERE id = ?",
            expenseId,
        )

    private data class Lock(
        val ownerTripMemberId: Long,
        val token: UUID,
        val expiresAt: Instant,
    )

    /** 기록자가 [TripFixture.recorderId]인 지출을 바로 넣습니다. 수정 시각은 1시간 전으로 둡니다. */
    private fun insertExpense(
        trip: TripFixture,
        lock: Lock? = null,
        settlementId: Long? = null,
        deleted: Boolean = false,
        paidDate: String = "2026-11-05",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, currency, " +
                    "paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, exchange_rate_source, " +
                    "krw_amount, edit_lock_owner_trip_member_id, edit_lock_token, edit_lock_expires_at, settlement_id, deleted_at, " +
                    "created_at, updated_at) " +
                    "VALUES (?, ?, '식사', 'EQUAL', 12000, 0, 12000, 'KRW', ?::date, ?, ?, 'CARD', 1, 'MANUAL', 12000, ?, ?, ?, ?, " +
                    "?, now() - interval '1 hour', now() - interval '1 hour') RETURNING id",
                Long::class.java,
                trip.tripId,
                UUID.randomUUID(),
                paidDate,
                trip.recorderId,
                trip.recorderId,
                lock?.ownerTripMemberId,
                lock?.token,
                lock?.let { Timestamp.from(it.expiresAt) },
                settlementId,
                if (deleted) Timestamp.from(Instant.now().minusSeconds(60)) else null,
            ),
        )

    /** 잠금과 정산 점유가 없는 지출 [count]개를 한 번에 넣고 ID를 오름차순으로 반환합니다. */
    private fun insertExpenses(
        trip: TripFixture,
        count: Int,
    ): List<Long> =
        jdbc
            .queryForList(
                "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, currency, " +
                    "paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, exchange_rate_source, " +
                    "krw_amount, created_at, updated_at) " +
                    "SELECT ?, gen_random_uuid(), '식사', 'EQUAL', 12000, 0, 12000, 'KRW', '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', 12000, " +
                    "now(), now() FROM generate_series(1, ?) RETURNING id",
                Long::class.java,
                trip.tripId,
                trip.recorderId,
                trip.recorderId,
                count,
            ).map { checkNotNull(it) }
            .sorted()

    private fun insertSettlement(tripId: Long): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, settlement_method, status, created_at, updated_at) " +
                    "VALUES (?, 'SINGLE_CURRENCY', 'IN_PROGRESS', now(), now()) RETURNING id",
                Long::class.java,
                tripId,
            ),
        )

    private fun createTrip(status: String = "CONFIRMED"): TripFixture {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 4, ?::trip_status, ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    status,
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

    private fun addTripMember(
        tripId: Long,
        memberId: Long,
        tripNickname: String,
        role: String,
        status: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?::trip_member_role, ?::trip_member_status, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                memberId,
                tripNickname,
                role,
                status,
            ),
        )

    private data class TripFixture(
        val tripId: Long,
        val adminMemberId: Long,
        val adminId: Long,
        val recorderMemberId: Long,
        val recorderId: Long,
    )
}
