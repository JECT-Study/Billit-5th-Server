package com.ject.module.expense.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.ExpenseDraft
import com.ject.module.expense.domain.ExpenseDraftItem
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.expense.domain.ExpenseDraftResult
import com.ject.module.expense.domain.ExpenseErrorCode
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.expense.domain.RateSource
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.expense.domain.SplitType
import com.ject.module.member.usecase.WithdrawMemberUseCase
import com.ject.module.trip.usecase.DeleteTripUseCase
import com.ject.module.trip.usecase.LeaveTripUseCase
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.datasource.DataSourceUtils
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource

class CreateExpenseDraftUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var createExpenseDraftUseCase: CreateExpenseDraftUseCase

    @Autowired
    private lateinit var deleteExpenseDraftUseCase: DeleteExpenseDraftUseCase

    @Autowired
    private lateinit var updateExpenseDraftUseCase: UpdateExpenseDraftUseCase

    @Autowired
    private lateinit var leaveTripUseCase: LeaveTripUseCase

    @Autowired
    private lateinit var withdrawMemberUseCase: WithdrawMemberUseCase

    @Autowired
    private lateinit var deleteTripUseCase: DeleteTripUseCase

    @MockitoSpyBean
    private lateinit var expenseDraftRepository: ExpenseDraftRepository

    @Autowired
    private lateinit var dataSource: DataSource

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM expense_draft WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
        }

        test("지출명만 보낸 지출 임시저장본을 저장하면 분배 방식은 EQUAL, 나머지 입력값은 비워 저장하고 지출은 만들지 않는다") {
            // given
            val trip = confirmedTrip()

            // when
            val result = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("저녁 식사"))

            // then
            assertSoftly {
                result.tripId shouldBe trip.tripId
                result.createdByTripMemberId shouldBe trip.memberId
                result.name shouldBe "저녁 식사"
                result.splitType shouldBe SplitType.EQUAL
                result.amount shouldBe null
                result.tripMemberIds shouldBe emptyList()
                result.items shouldBe emptyList()
                findDraftRow(result.expenseDraftId) shouldBe
                    mapOf(
                        "split_type" to "EQUAL",
                        "currency" to null,
                        "paid_date" to null,
                        "payment_method" to null,
                        "payer_trip_member_id" to null,
                        "amount" to null,
                        "exchange_rate" to null,
                        "trip_member_ids" to "[]",
                        "items" to "[]",
                    )
                countRows("expense", trip.tripId) shouldBe 0
            }
        }

        test("분배 방식이 EQUAL인데 품목도 보낸 지출 임시저장본도 저장하고 부담자와 품목을 받은 순서대로, 금액은 소수점 이하 2자리 문자열로 저장한다") {
            // given
            val trip = confirmedTrip()
            val command =
                nameOnly("저녁 식사").copy(
                    currency = ExpenseCurrency.USD,
                    paidDate = LocalDate.parse("2026-11-05"),
                    paymentMethod = PaymentMethod.CASH,
                    payerTripMemberId = trip.memberId,
                    amount = BigDecimal("88.00"),
                    discountAmount = BigDecimal("0.50"),
                    exchangeRate = BigDecimal("1400.25"),
                    exchangeRateSource = RateSource.AUTO,
                    exchangeRateProvider = "KEXIM",
                    exchangeRateBaseDate = LocalDate.parse("2026-11-04"),
                    tripMemberIds = listOf(trip.memberId, trip.adminId),
                    items =
                        listOf(
                            ExpenseDraftItem("파스타", BigDecimal("30.00"), null, listOf(trip.memberId, trip.adminId)),
                            ExpenseDraftItem(null, BigDecimal("58.00"), BigDecimal("0.00"), emptyList()),
                        ),
                )

            // when
            val result = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), command)

            // then
            assertSoftly {
                result shouldBe
                    ExpenseDraftResult(
                        expenseDraftId = result.expenseDraftId,
                        tripId = trip.tripId,
                        createdByTripMemberId = trip.memberId,
                        name = "저녁 식사",
                        splitType = SplitType.EQUAL,
                        currency = ExpenseCurrency.USD,
                        paidDate = LocalDate.parse("2026-11-05"),
                        paymentMethod = PaymentMethod.CASH,
                        payerTripMemberId = trip.memberId,
                        amount = BigDecimal("88.00"),
                        discountAmount = BigDecimal("0.50"),
                        exchangeRate = BigDecimal("1400.250000000000"),
                        exchangeRateSource = RateSource.AUTO,
                        exchangeRateProvider = "KEXIM",
                        exchangeRateBaseDate = LocalDate.parse("2026-11-04"),
                        tripMemberIds = listOf(trip.memberId, trip.adminId),
                        items =
                            listOf(
                                ExpenseDraftItem("파스타", BigDecimal("30.00"), null, listOf(trip.memberId, trip.adminId)),
                                ExpenseDraftItem(null, BigDecimal("58.00"), BigDecimal("0.00"), emptyList()),
                            ),
                        savedAt = result.savedAt,
                    )
                storedJsonEquals(
                    result.expenseDraftId,
                    tripMemberIds = "[${trip.memberId}, ${trip.adminId}]",
                    items =
                        """
                        [
                          {"name": "파스타", "amount": "30.00", "original_name": null, "discount_amount": null,
                           "trip_member_ids": [${trip.memberId}, ${trip.adminId}]},
                          {"name": null, "amount": "58.00", "original_name": null, "discount_amount": "0.00", "trip_member_ids": []}
                        ]
                        """,
                ) shouldBe true
            }
        }

        test("확정 전 여행에 지출 임시저장본을 저장하면 409 EXPENSE_TRIP_NOT_CONFIRMED로 거절하고 저장하지 않는다") {
            // given
            val trip = confirmedTrip(status = "UNCONFIRMED")

            // when
            val exception =
                shouldThrow<BusinessException> {
                    createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))
                }

            // then
            assertSoftly {
                exception.errorCode shouldBe ExpenseErrorCode.TRIP_NOT_CONFIRMED
                countRows("expense_draft", trip.tripId) shouldBe 0
            }
        }

        test("참여하지 않은 회원이 확정 전 여행에 지출 임시저장본을 저장하면 409가 아닌 403으로 거절한다") {
            // given
            val trip = confirmedTrip(status = "UNCONFIRMED")
            val outsiderMemberId = createMember()

            // when
            val exception =
                shouldThrow<BusinessException> {
                    createExpenseDraftUseCase.create(outsiderMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))
                }

            // then
            exception.errorCode shouldBe CommonErrorCode.FORBIDDEN
        }

        test("나간 회원이 지출 임시저장본을 저장하면 403으로 거절하고 저장하지 않는다") {
            // given
            val trip = confirmedTrip()

            // when
            val exception =
                shouldThrow<BusinessException> {
                    createExpenseDraftUseCase.create(trip.leftMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))
                }

            // then
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.FORBIDDEN
                countRows("expense_draft", trip.tripId) shouldBe 0
            }
        }

        test("탈퇴한 회원이 지출 임시저장본을 저장하면 참여 확인보다 먼저 401로 거절한다") {
            // given
            val trip = confirmedTrip()
            withdrawMemberUseCase.withdraw(trip.memberMemberId, emptySet(), null)

            // when
            val exception =
                shouldThrow<BusinessException> {
                    createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))
                }

            // then
            exception.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
        }

        test("삭제된 여행에 지출 임시저장본을 저장하면 404로 거절한다") {
            // given
            val trip = confirmedTrip()
            jdbc.update("UPDATE trip SET deleted_at = now() WHERE id = ?", trip.tripId)

            // when
            val exception =
                shouldThrow<BusinessException> {
                    createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))
                }

            // then
            exception.errorCode shouldBe CommonErrorCode.NOT_FOUND
        }

        test("같은 회원이 같은 고유키로 다시 저장하면 새로 만들지 않고 처음 만든 지출 임시저장본의 현재 값을 반환한다") {
            // given
            val trip = confirmedTrip()
            val idempotencyKey = UUID.randomUUID()
            val created = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, idempotencyKey, nameOnly("식사"))
            val updated = updateExpenseDraftUseCase.update(trip.memberMemberId, trip.tripId, created.expenseDraftId, nameOnly("저녁 식사"))

            // when
            val result = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, idempotencyKey, nameOnly("다른 이름"))

            // then
            assertSoftly {
                result shouldBe updated
                countRows("expense_draft", trip.tripId) shouldBe 1
            }
        }

        test("다른 회원이 사용한 고유키로 지출 임시저장본을 저장하면 409 EXPENSE_IDEMPOTENCY_KEY_REUSED로 거절한다") {
            // given
            val trip = confirmedTrip()
            val idempotencyKey = UUID.randomUUID()
            createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, idempotencyKey, nameOnly("식사"))

            // when
            val exception =
                shouldThrow<BusinessException> {
                    createExpenseDraftUseCase.create(trip.adminMemberId, trip.tripId, idempotencyKey, nameOnly("식사"))
                }

            // then
            assertSoftly {
                exception.errorCode shouldBe ExpenseErrorCode.IDEMPOTENCY_KEY_REUSED
                countRows("expense_draft", trip.tripId) shouldBe 1
            }
        }

        test("같은 회원이 다른 여행에서 사용한 고유키로 지출 임시저장본을 저장하면 409 EXPENSE_IDEMPOTENCY_KEY_REUSED로 거절한다") {
            // given
            val trip = confirmedTrip()
            val otherTrip = confirmedTrip()
            addTripMember(otherTrip.tripId, trip.memberMemberId, "서연", "MEMBER", "MEMBER")
            val idempotencyKey = UUID.randomUUID()
            createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, idempotencyKey, nameOnly("식사"))

            // when
            val exception =
                shouldThrow<BusinessException> {
                    createExpenseDraftUseCase.create(trip.memberMemberId, otherTrip.tripId, idempotencyKey, nameOnly("식사"))
                }

            // then
            assertSoftly {
                exception.errorCode shouldBe ExpenseErrorCode.IDEMPOTENCY_KEY_REUSED
                countRows("expense_draft", otherTrip.tripId) shouldBe 0
            }
        }

        test("지출 임시저장본을 삭제한 뒤 같은 고유키로 저장하면 새 지출 임시저장본을 만든다") {
            // given
            val trip = confirmedTrip()
            val idempotencyKey = UUID.randomUUID()
            val deleted = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, idempotencyKey, nameOnly("식사"))
            deleteExpenseDraftUseCase.delete(trip.memberMemberId, trip.tripId, deleted.expenseDraftId)

            // when
            val result = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, idempotencyKey, nameOnly("저녁 식사"))

            // then
            assertSoftly {
                (result.expenseDraftId == deleted.expenseDraftId) shouldBe false
                result.name shouldBe "저녁 식사"
                countRows("expense_draft", trip.tripId) shouldBe 1
            }
        }

        test("같은 고유키의 저장이 동시에 오면 지출 임시저장본을 한 건만 저장하고 모든 요청에 그 지출 임시저장본을 반환한다") {
            // given
            val trip = confirmedTrip()
            val idempotencyKey = UUID.randomUUID()
            // 두 요청이 모두 기존 지출 임시저장본 없음을 확인한 뒤에 저장하도록 첫 조회 두 번을 맞춥니다.
            val barrier = CyclicBarrier(2)
            val lookups = AtomicInteger()
            doAnswer { invocation ->
                val result = invocation.callRealMethod()
                if (lookups.incrementAndGet() <= 2) {
                    barrier.await(10, TimeUnit.SECONDS)
                }
                result
            }.`when`(expenseDraftRepository).findDraftByIdempotencyKey(idempotencyKey)
            val executor = Executors.newFixedThreadPool(2)

            // when
            val results =
                try {
                    List(2) {
                        executor.submit<ExpenseDraftResult> {
                            createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, idempotencyKey, nameOnly("식사"))
                        }
                    }.map { it.get(30, TimeUnit.SECONDS) }
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                // 세 번째 조회는 늦은 요청이 고유키 유니크 제약 위반으로 롤백된 뒤 먼저 저장된 지출 임시저장본을 다시 찾는 조회입니다.
                lookups.get() shouldBe 3
                results[0] shouldBe results[1]
                countRows("expense_draft", trip.tripId) shouldBe 1
            }
        }

        test("같은 고유키의 동시 저장에서 먼저 저장한 지출 임시저장본이 늦은 요청의 재조회 전에 지워지면 늦은 요청은 새로 저장하지 않고 409로 거절한다") {
            // given
            val trip = confirmedTrip()
            val idempotencyKey = UUID.randomUUID()
            val barrier = CyclicBarrier(2)
            val lookups = AtomicInteger()
            doAnswer { invocation ->
                val lookup = lookups.incrementAndGet()
                // 세 번째 조회는 늦은 요청이 고유키 유니크 제약 위반으로 롤백된 뒤의 재조회입니다. 그 직전에 먼저 저장된 지출 임시저장본을 지웁니다.
                if (lookup == 3) {
                    jdbc.update("DELETE FROM expense_draft WHERE idempotency_key = ?", idempotencyKey)
                }
                val result = invocation.callRealMethod()
                if (lookup <= 2) {
                    barrier.await(10, TimeUnit.SECONDS)
                }
                result
            }.`when`(expenseDraftRepository).findDraftByIdempotencyKey(idempotencyKey)
            val executor = Executors.newFixedThreadPool(2)

            // when
            val results =
                try {
                    List(2) {
                        executor.submit<ExpenseDraftResult> {
                            createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, idempotencyKey, nameOnly("식사"))
                        }
                    }.map { runCatching { it.get(30, TimeUnit.SECONDS) } }
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                lookups.get() shouldBe 3
                results.count { it.isSuccess } shouldBe 1
                val exception =
                    (results.single { it.isFailure }.exceptionOrNull() as ExecutionException).cause.shouldBeInstanceOf<BusinessException>()
                exception.errorCode shouldBe ExpenseErrorCode.IDEMPOTENCY_KEY_REUSED
                countRows("expense_draft", trip.tripId) shouldBe 0
            }
        }

        test("지출 임시저장본 저장이 커밋하기 전에 같은 회원의 나가기가 오면 나가기는 저장의 커밋을 기다렸다가 그 지출 임시저장본을 지운다") {
            // given
            val trip = confirmedTrip()

            // when
            val (create, leave) = createThenRun(trip) { leaveTripUseCase.leave(trip.memberMemberId, trip.tripId) }

            // then
            assertSoftly {
                create.exceptionOrNull() shouldBe null
                leave.exceptionOrNull() shouldBe null
                countRows("expense_draft", trip.tripId) shouldBe 0
            }
        }

        test("지출 임시저장본 저장이 커밋하기 전에 같은 회원의 탈퇴가 오면 탈퇴는 저장의 커밋을 기다렸다가 그 지출 임시저장본을 지운다") {
            // given
            val trip = confirmedTrip()

            // when
            val (create, withdraw) = createThenRun(trip) { withdrawMemberUseCase.withdraw(trip.memberMemberId, emptySet(), null) }

            // then
            assertSoftly {
                create.exceptionOrNull() shouldBe null
                withdraw.exceptionOrNull() shouldBe null
                countRows("expense_draft", trip.tripId) shouldBe 0
            }
        }

        test("지출 임시저장본 저장이 커밋하기 전에 관리자의 탈퇴가 오면 탈퇴는 저장의 커밋을 기다렸다가 여행을 삭제하고 그 지출 임시저장본을 지운다") {
            // given
            val trip = confirmedTrip()

            // when
            val (create, withdraw) = createThenRun(trip) { withdrawMemberUseCase.withdraw(trip.adminMemberId, emptySet(), null) }

            // then
            assertSoftly {
                create.exceptionOrNull() shouldBe null
                withdraw.exceptionOrNull() shouldBe null
                countRows("expense_draft", trip.tripId) shouldBe 0
            }
        }

        test("지출 임시저장본 저장이 커밋하기 전에 여행 삭제가 오면 삭제는 저장의 커밋을 기다렸다가 여행을 삭제하고 그 지출 임시저장본을 지운다") {
            // given
            val trip = confirmedTrip()

            // when
            val (create, delete) = createThenRun(trip) { deleteTripUseCase.delete(trip.adminMemberId, trip.tripId) }

            // then
            assertSoftly {
                create.exceptionOrNull() shouldBe null
                delete.exceptionOrNull() shouldBe null
                countRows("expense_draft", trip.tripId) shouldBe 0
            }
        }

        test("여행 행 잠금을 기다리는 나가기 뒤에 같은 회원의 지출 임시저장본 저장이 오면 저장은 나가기가 끝난 뒤 403으로 거절하고 지출 임시저장본을 남기지 않는다") {
            // given
            val trip = confirmedTrip()
            val executor = Executors.newFixedThreadPool(2)

            // when
            val result =
                try {
                    dataSource.connection.use { connection ->
                        connection.autoCommit = false
                        connection.createStatement().use { it.execute("SELECT id FROM trip WHERE id = ${trip.tripId} FOR UPDATE") }
                        val leave = executor.submit(Callable { leaveTripUseCase.leave(trip.memberMemberId, trip.tripId) })
                        awaitLockWaiters(connection)
                        val create =
                            executor.submit(
                                Callable {
                                    createExpenseDraftUseCase.create(
                                        trip.memberMemberId,
                                        trip.tripId,
                                        UUID.randomUUID(),
                                        nameOnly("식사"),
                                    )
                                },
                            )
                        awaitLockWaiters(connection, waiters = 2)
                        connection.commit()
                        leave.get(20, TimeUnit.SECONDS)
                        runCatching { create.get(20, TimeUnit.SECONDS) }
                    }
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                val exception = (result.exceptionOrNull() as ExecutionException).cause.shouldBeInstanceOf<BusinessException>()
                exception.errorCode shouldBe CommonErrorCode.FORBIDDEN
                countRows("expense_draft", trip.tripId) shouldBe 0
            }
        }

        test("회원 행 잠금을 기다리는 탈퇴 뒤에 같은 회원의 지출 임시저장본 저장이 오면 저장은 탈퇴가 끝난 뒤 401로 거절하고 지출 임시저장본을 남기지 않는다") {
            // given
            val trip = confirmedTrip()
            val executor = Executors.newFixedThreadPool(2)

            // when
            val result =
                try {
                    dataSource.connection.use { connection ->
                        connection.autoCommit = false
                        connection.createStatement().use {
                            it.execute(
                                "SELECT id FROM member WHERE id = ${trip.memberMemberId} FOR UPDATE",
                            )
                        }
                        val withdraw = executor.submit(Callable { withdrawMemberUseCase.withdraw(trip.memberMemberId, emptySet(), null) })
                        awaitLockWaiters(connection)
                        val create =
                            executor.submit(
                                Callable {
                                    createExpenseDraftUseCase.create(
                                        trip.memberMemberId,
                                        trip.tripId,
                                        UUID.randomUUID(),
                                        nameOnly("식사"),
                                    )
                                },
                            )
                        awaitLockWaiters(connection, waiters = 2)
                        connection.commit()
                        withdraw.get(20, TimeUnit.SECONDS)
                        runCatching { create.get(20, TimeUnit.SECONDS) }
                    }
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                val exception = (result.exceptionOrNull() as ExecutionException).cause.shouldBeInstanceOf<BusinessException>()
                exception.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
                countRows("expense_draft", trip.tripId) shouldBe 0
            }
        }

        test("여행 행 잠금을 기다리는 관리자 탈퇴 뒤에 다른 참여자의 지출 임시저장본 저장이 오면 저장은 여행 삭제 뒤 404로 거절하고 지출 임시저장본을 남기지 않는다") {
            // given
            val trip = confirmedTrip()
            val executor = Executors.newFixedThreadPool(2)

            // when
            val result =
                try {
                    dataSource.connection.use { connection ->
                        connection.autoCommit = false
                        connection.createStatement().use { it.execute("SELECT id FROM trip WHERE id = ${trip.tripId} FOR UPDATE") }
                        val withdraw = executor.submit(Callable { withdrawMemberUseCase.withdraw(trip.adminMemberId, emptySet(), null) })
                        awaitLockWaiters(connection)
                        val create =
                            executor.submit(
                                Callable {
                                    createExpenseDraftUseCase.create(
                                        trip.memberMemberId,
                                        trip.tripId,
                                        UUID.randomUUID(),
                                        nameOnly("식사"),
                                    )
                                },
                            )
                        awaitLockWaiters(connection, waiters = 2)
                        connection.commit()
                        withdraw.get(20, TimeUnit.SECONDS)
                        runCatching { create.get(20, TimeUnit.SECONDS) }
                    }
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                val exception = (result.exceptionOrNull() as ExecutionException).cause.shouldBeInstanceOf<BusinessException>()
                exception.errorCode shouldBe CommonErrorCode.NOT_FOUND
                countRows("expense_draft", trip.tripId) shouldBe 0
            }
        }
    }

    /**
     * 참여자의 지출 임시저장본 저장이 행을 넣고 커밋하기 전에 멈춘 사이 [action]을 시작합니다.
     * [action]이 저장 트랜잭션의 잠금을 기다리는 것을 확인한 뒤 저장을 커밋하고, 저장과 [action]의 결과를 반환합니다.
     */
    private fun <T> createThenRun(
        trip: TripFixture,
        action: () -> T,
    ): Pair<Result<ExpenseDraftResult>, Result<T>> {
        val inserted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val createPid = AtomicInteger()
        doAnswer { invocation ->
            val expenseDraftId = invocation.callRealMethod()
            createPid.set(currentBackendPid())
            inserted.countDown()
            release.await(20, TimeUnit.SECONDS)
            expenseDraftId
        }.`when`(expenseDraftRepository).saveDraft(anyDraft())
        val executor = Executors.newFixedThreadPool(2)
        try {
            val create =
                executor.submit(
                    Callable { createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사")) },
                )
            check(inserted.await(10, TimeUnit.SECONDS)) { "지출 임시저장본 저장이 행을 넣지 않았습니다." }
            val other = executor.submit(Callable { action() })
            awaitLockWaiters(createPid.get())
            release.countDown()
            return runCatching { create.get(20, TimeUnit.SECONDS) } to runCatching { other.get(20, TimeUnit.SECONDS) }
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    /** 지금 스레드의 트랜잭션이 쓰는 DB 연결의 PostgreSQL 백엔드 프로세스 ID입니다. */
    private fun currentBackendPid(): Int {
        val connection = DataSourceUtils.getConnection(dataSource)
        try {
            check(DataSourceUtils.isConnectionTransactional(connection, dataSource)) { "지출 임시저장본 저장 트랜잭션의 연결이 아닙니다." }
            return connection.createStatement().use { statement ->
                statement.executeQuery("SELECT pg_backend_pid()").use {
                    it.next()
                    it.getInt(1)
                }
            }
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource)
        }
    }

    private fun anyDraft(): ExpenseDraft = any(ExpenseDraft::class.java) ?: ExpenseDraft.create(0, 0, UUID.randomUUID(), nameOnly("식사"))

    private fun nameOnly(name: String): SaveExpenseDraftCommand =
        SaveExpenseDraftCommand(
            name = name,
            splitType = SplitType.EQUAL,
            currency = null,
            paidDate = null,
            paymentMethod = null,
            payerTripMemberId = null,
            amount = null,
            discountAmount = null,
            exchangeRate = null,
            exchangeRateSource = null,
            exchangeRateProvider = null,
            exchangeRateBaseDate = null,
            tripMemberIds = emptyList(),
            items = emptyList(),
        )

    private fun findDraftRow(expenseDraftId: Long): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT split_type::text AS split_type, currency, paid_date, payment_method::text AS payment_method, payer_trip_member_id, " +
                "amount, exchange_rate, trip_member_ids::text AS trip_member_ids, items::text AS items FROM expense_draft WHERE id = ?",
            expenseDraftId,
        )

    /** 저장한 JSONB 값이 기대한 JSON과 같은지 DB에서 비교합니다. 키 순서와 공백은 비교하지 않고, 문자열과 숫자는 구분합니다. */
    private fun storedJsonEquals(
        expenseDraftId: Long,
        tripMemberIds: String,
        items: String,
    ): Boolean =
        checkNotNull(
            jdbc.queryForObject(
                "SELECT trip_member_ids = ?::jsonb AND items = ?::jsonb FROM expense_draft WHERE id = ?",
                Boolean::class.java,
                tripMemberIds,
                items,
                expenseDraftId,
            ),
        )

    private fun countRows(
        table: String,
        tripId: Long,
    ): Long = checkNotNull(jdbc.queryForObject("SELECT count(*) FROM $table WHERE trip_id = ?", Long::class.java, tripId))

    private fun confirmedTrip(status: String = "CONFIRMED"): TripFixture {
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
        val memberMemberId = createMember()
        val leftMemberId = createMember()
        return TripFixture(
            tripId = tripId,
            adminMemberId = adminMemberId,
            adminId = addTripMember(tripId, adminMemberId, "민지", "ADMIN", "MEMBER"),
            memberMemberId = memberMemberId,
            memberId = addTripMember(tripId, memberMemberId, "지훈", "MEMBER", "MEMBER"),
            leftMemberId = leftMemberId,
        ).also { addTripMember(tripId, leftMemberId, "하준", "MEMBER", "LEFT") }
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
        memberId: Long?,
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
        val memberMemberId: Long,
        val memberId: Long,
        val leftMemberId: Long,
    )
}
