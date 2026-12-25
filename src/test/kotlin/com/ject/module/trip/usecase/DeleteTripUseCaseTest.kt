package com.ject.module.trip.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.CreateExpenseCommand
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.expense.domain.RateSource
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.expense.domain.SplitType
import com.ject.module.expense.usecase.CreateExpenseDraftUseCase
import com.ject.module.expense.usecase.CreateExpenseUseCase
import com.ject.module.settlement.domain.StartSettlementPreparationCommand
import com.ject.module.settlement.usecase.StartSettlementPreparationUseCase
import com.ject.module.trip.domain.TripErrorCode
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 지출이나 진행 중이거나 완료한 정산이 있는 여행의 삭제를 막는지, 삭제와 지출 저장·정산 준비 시작이 동시에 들어와도 기록이 남은 여행이 삭제되지 않는지 실제 PostgreSQL에서 확인합니다. */
class DeleteTripUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var deleteTripUseCase: DeleteTripUseCase

    @Autowired
    private lateinit var createExpenseUseCase: CreateExpenseUseCase

    @Autowired
    private lateinit var startSettlementPreparationUseCase: StartSettlementPreparationUseCase

    @Autowired
    private lateinit var createExpenseDraftUseCase: CreateExpenseDraftUseCase

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            deleteNotificationsAfterAsyncEvents()
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM expense_share_amount WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense_draft WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id -> jdbc.update("DELETE FROM member WHERE id = ?", id) }
            memberIds.clear()
        }

        test("지출이 없는 여행을 관리자가 삭제하면 삭제 시각을 저장한다") {
            // given
            val trip = confirmedTrip()

            // when
            deleteTripUseCase.delete(trip.adminMemberId, trip.tripId)

            // then
            findDeletedAt(trip.tripId) shouldNotBe null
        }

        test("지출 임시저장본만 있는 여행을 관리자가 삭제하면 여행을 삭제하고 다른 참여자의 것까지 그 여행의 지출 임시저장본을 모두 지운다") {
            // given
            val trip = confirmedTrip()
            val memberMemberId = createMember()
            jdbc.update(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, '지훈', 'MEMBER', 'MEMBER', now(), now())",
                trip.tripId,
                memberMemberId,
            )
            createExpenseDraftUseCase.create(trip.adminMemberId, trip.tripId, UUID.randomUUID(), draft())
            createExpenseDraftUseCase.create(memberMemberId, trip.tripId, UUID.randomUUID(), draft())

            // when
            deleteTripUseCase.delete(trip.adminMemberId, trip.tripId)

            // then
            assertSoftly {
                findDeletedAt(trip.tripId) shouldNotBe null
                checkNotNull(
                    jdbc.queryForObject("SELECT count(*) FROM expense_draft WHERE trip_id = ?", Int::class.java, trip.tripId),
                ) shouldBe
                    0
            }
        }

        test("삭제되지 않은 지출이 있는 여행을 삭제하면 409로 거절하고 여행을 남긴다") {
            // given
            val trip = confirmedTrip()
            createExpenseUseCase.create(trip.adminMemberId, trip.tripId, UUID.randomUUID(), expense(trip.adminId))

            // when
            val exception = shouldThrow<BusinessException> { deleteTripUseCase.delete(trip.adminMemberId, trip.tripId) }

            // then
            assertSoftly {
                exception.errorCode shouldBe TripErrorCode.RECORDS_EXIST
                findDeletedAt(trip.tripId) shouldBe null
            }
        }

        test("지출이 모두 삭제된 여행은 삭제할 수 있다") {
            // given
            val trip = confirmedTrip()
            val expenseId =
                createExpenseUseCase.create(trip.adminMemberId, trip.tripId, UUID.randomUUID(), expense(trip.adminId)).expenseId
            jdbc.update("UPDATE expense SET deleted_at = now() WHERE id = ?", expenseId)

            // when
            deleteTripUseCase.delete(trip.adminMemberId, trip.tripId)

            // then
            findDeletedAt(trip.tripId) shouldNotBe null
        }

        listOf("IN_PROGRESS", "COMPLETED").forEach { status ->
            test("지출이 없어도 $status 정산이 있는 여행을 삭제하면 409로 거절하고 여행을 남긴다") {
                // given
                val trip = confirmedTrip()
                insertSettlement(trip.tripId, status, deleted = false)

                // when
                val exception = shouldThrow<BusinessException> { deleteTripUseCase.delete(trip.adminMemberId, trip.tripId) }

                // then
                assertSoftly {
                    exception.errorCode shouldBe TripErrorCode.RECORDS_EXIST
                    findDeletedAt(trip.tripId) shouldBe null
                }
            }
        }

        test("여행을 삭제하면 비로그인 참여자의 이름을 지우고 회원의 여행방 닉네임은 남긴다") {
            // given
            val trip = confirmedTrip()
            val guestId =
                checkNotNull(
                    jdbc.queryForObject(
                        "INSERT INTO trip_member (trip_id, trip_nickname, role, status, created_at, updated_at) " +
                            "VALUES (?, '지훈', 'MEMBER', 'GUEST', now(), now()) RETURNING id",
                        Long::class.java,
                        trip.tripId,
                    ),
                )

            // when
            deleteTripUseCase.delete(trip.adminMemberId, trip.tripId)

            // then
            val guest = jdbc.queryForMap("SELECT status::text AS status, trip_nickname FROM trip_member WHERE id = ?", guestId)
            val adminNickname =
                jdbc.queryForObject(
                    "SELECT trip_nickname FROM trip_member WHERE trip_id = ? AND member_id = ?",
                    String::class.java,
                    trip.tripId,
                    trip.adminMemberId,
                )
            assertSoftly {
                findDeletedAt(trip.tripId) shouldNotBe null
                guest["status"] shouldBe "WITHDRAWN"
                guest["trip_nickname"] shouldBe null
                adminNickname shouldBe "민지"
            }
        }

        test("지출이 없고 CANCELED 정산만 있는 여행은 삭제할 수 있고 정산은 남는다") {
            // given
            val trip = confirmedTrip()
            insertSettlement(trip.tripId, "CANCELED", deleted = false)

            // when
            deleteTripUseCase.delete(trip.adminMemberId, trip.tripId)

            // then
            assertSoftly {
                findDeletedAt(trip.tripId) shouldNotBe null
                countSettlements(trip.tripId) shouldBe 1
            }
        }

        test("CANCELED 정산만 있어도 삭제되지 않은 지출이 남은 여행을 삭제하면 409로 거절한다") {
            // given
            val trip = confirmedTrip()
            createExpenseUseCase.create(trip.adminMemberId, trip.tripId, UUID.randomUUID(), expense(trip.adminId))
            insertSettlement(trip.tripId, "CANCELED", deleted = false)

            // when
            val exception = shouldThrow<BusinessException> { deleteTripUseCase.delete(trip.adminMemberId, trip.tripId) }

            // then
            assertSoftly {
                exception.errorCode shouldBe TripErrorCode.RECORDS_EXIST
                findDeletedAt(trip.tripId) shouldBe null
            }
        }

        test("지출이 없고 논리 삭제한 DRAFT 정산만 남은 여행은 삭제할 수 있다") {
            // given
            val trip = confirmedTrip()
            insertSettlement(trip.tripId, "DRAFT", deleted = true)

            // when
            deleteTripUseCase.delete(trip.adminMemberId, trip.tripId)

            // then
            findDeletedAt(trip.tripId) shouldNotBe null
        }

        test("지출이 남은 여행에 삭제와 정산 준비를 동시에 요청하면 정산 준비는 성공하고 여행은 삭제되지 않는다") {
            repeat(REPEAT_COUNT) {
                // given
                val trip = confirmedTrip()
                val expenseId =
                    createExpenseUseCase.create(trip.adminMemberId, trip.tripId, UUID.randomUUID(), expense(trip.adminId)).expenseId
                val barrier = CyclicBarrier(2)
                val executor = Executors.newFixedThreadPool(2)

                // when
                val start =
                    executor.submit<Throwable?> {
                        barrier.await()
                        runCatching {
                            startSettlementPreparationUseCase.start(
                                trip.adminMemberId,
                                trip.tripId,
                                StartSettlementPreparationCommand(listOf(expenseId)),
                            )
                        }.exceptionOrNull()
                    }
                val delete =
                    executor.submit<Throwable?> {
                        barrier.await()
                        runCatching { deleteTripUseCase.delete(trip.adminMemberId, trip.tripId) }.exceptionOrNull()
                    }
                val startFailure = start.get(30, TimeUnit.SECONDS)
                val deleteFailure = delete.get(30, TimeUnit.SECONDS)
                executor.shutdown()

                // then
                assertSoftly {
                    startFailure shouldBe null
                    (deleteFailure as BusinessException).errorCode shouldBe TripErrorCode.RECORDS_EXIST
                    findDeletedAt(trip.tripId) shouldBe null
                    countSettlements(trip.tripId) shouldBe 1
                }
            }
        }

        test("지출이 없어 삭제된 여행에 정산 준비를 시작하면 404로 거절하고 정산을 남기지 않는다") {
            // given
            val trip = confirmedTrip()
            val expenseId =
                createExpenseUseCase.create(trip.adminMemberId, trip.tripId, UUID.randomUUID(), expense(trip.adminId)).expenseId
            jdbc.update("UPDATE expense SET deleted_at = now() WHERE id = ?", expenseId)
            deleteTripUseCase.delete(trip.adminMemberId, trip.tripId)

            // when
            val exception =
                shouldThrow<BusinessException> {
                    startSettlementPreparationUseCase.start(
                        trip.adminMemberId,
                        trip.tripId,
                        StartSettlementPreparationCommand(listOf(expenseId)),
                    )
                }

            // then
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.NOT_FOUND
                countSettlements(trip.tripId) shouldBe 0
            }
        }

        test("여행 삭제와 지출 저장이 동시에 들어오면 지출이 남은 여행은 삭제되지 않는다") {
            repeat(REPEAT_COUNT) {
                // given
                val trip = confirmedTrip()
                val barrier = CyclicBarrier(2)
                val executor = Executors.newFixedThreadPool(2)

                // when
                val save =
                    executor.submit<Throwable?> {
                        barrier.await()
                        runCatching {
                            createExpenseUseCase.create(
                                trip.adminMemberId,
                                trip.tripId,
                                UUID.randomUUID(),
                                expense(trip.adminId),
                            )
                        }.exceptionOrNull()
                    }
                val delete =
                    executor.submit<Throwable?> {
                        barrier.await()
                        runCatching { deleteTripUseCase.delete(trip.adminMemberId, trip.tripId) }.exceptionOrNull()
                    }
                val saveFailure = save.get(30, TimeUnit.SECONDS)
                val deleteFailure = delete.get(30, TimeUnit.SECONDS)
                executor.shutdown()

                // then
                val deleted = findDeletedAt(trip.tripId) != null
                val expenses = countActiveExpenses(trip.tripId)
                assertSoftly {
                    (deleted && expenses > 0) shouldBe false
                    if (deleted) {
                        (saveFailure as BusinessException).errorCode shouldBe CommonErrorCode.NOT_FOUND
                    } else {
                        (deleteFailure as BusinessException).errorCode shouldBe TripErrorCode.RECORDS_EXIST
                    }
                }
            }
        }
    }

    private fun confirmedTrip(): TripFixture {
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
        val adminMemberId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, created_at, updated_at) VALUES ('GOOGLE', 'ACTIVE', now(), now()) RETURNING id",
                    Long::class.java,
                ),
            )
        memberIds.add(adminMemberId)
        val adminId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                        "VALUES (?, ?, '민지', 'ADMIN', 'MEMBER', now(), now()) RETURNING id",
                    Long::class.java,
                    tripId,
                    adminMemberId,
                ),
            )
        return TripFixture(tripId, adminMemberId, adminId)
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

    private fun draft(): SaveExpenseDraftCommand =
        SaveExpenseDraftCommand(
            name = "식사",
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

    private fun expense(adminId: Long): CreateExpenseCommand =
        CreateExpenseCommand(
            name = "식사",
            splitType = SplitType.EQUAL,
            currency = ExpenseCurrency.KRW,
            paidDate = LocalDate.parse("2026-11-05"),
            paymentMethod = PaymentMethod.CARD,
            payerTripMemberId = adminId,
            amount = BigDecimal("12000.00"),
            discountAmount = BigDecimal("0.00"),
            exchangeRate = BigDecimal("1.00"),
            exchangeRateSource = RateSource.MANUAL,
            exchangeRateProvider = null,
            exchangeRateBaseDate = null,
            tripMemberIds = listOf(adminId),
            items = null,
        )

    private fun findDeletedAt(tripId: Long): Any? = jdbc.queryForObject("SELECT deleted_at FROM trip WHERE id = ?", Any::class.java, tripId)

    private fun insertSettlement(
        tripId: Long,
        status: String,
        deleted: Boolean,
    ) {
        jdbc.update(
            "INSERT INTO settlement (trip_id, settlement_method, status, created_at, updated_at, deleted_at) " +
                "VALUES (?, 'SINGLE_CURRENCY', ?::settlement_status, now(), now(), CASE WHEN ? THEN now() END)",
            tripId,
            status,
            deleted,
        )
    }

    private fun countSettlements(tripId: Long): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM settlement WHERE trip_id = ?", Int::class.java, tripId))

    private fun countActiveExpenses(tripId: Long): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM expense WHERE trip_id = ? AND deleted_at IS NULL", Int::class.java, tripId))

    private data class TripFixture(
        val tripId: Long,
        val adminMemberId: Long,
        val adminId: Long,
    )

    companion object {
        /** 두 요청의 도착 순서가 바뀌는 경우를 모두 보도록 여러 번 반복합니다. */
        private const val REPEAT_COUNT = 10
    }
}
