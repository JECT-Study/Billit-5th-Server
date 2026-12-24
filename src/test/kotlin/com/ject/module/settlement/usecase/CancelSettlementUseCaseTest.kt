package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.settlement.domain.SettlementCancellationResult
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.StartSettlementPreparationCommand
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

class CancelSettlementUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var cancelSettlementUseCase: CancelSettlementUseCase

    @Autowired
    private lateinit var receiveTransferUseCase: ReceiveTransferUseCase

    @Autowired
    private lateinit var startSettlementPreparationUseCase: StartSettlementPreparationUseCase

    @Autowired
    private lateinit var previewSettlementUseCase: PreviewSettlementUseCase

    @Autowired
    private lateinit var confirmSettlementUseCase: ConfirmSettlementUseCase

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

        test("확정한 정산을 취소하면 지출 점유를 풀고 스냅샷과 송금 관계를 남기며, 지출은 새 정산으로 다시 확정할 수 있다") {
            // given
            val trip = createTrip()
            val expenseId = insertExpense(trip, amount = 30000, payer = trip.adminId, sharer = trip.recorderId)
            val settlementId = confirm(trip, expenseId)
            val recordsBefore = findRecords(settlementId)

            // when
            val result = cancelSettlementUseCase.cancel(trip.adminMemberId, trip.tripId, settlementId)
            val releasedSettlementId = findExpenseSettlementId(expenseId)
            val nextSettlementId = confirm(trip, expenseId)

            // then
            assertSoftly {
                result shouldBe SettlementCancellationResult(settlementId, SettlementStatus.CANCELED)
                findStatus(settlementId) shouldBe "CANCELED"
                findCanceledAt(settlementId).shouldNotBeNull()
                releasedSettlementId shouldBe null
                findRecords(settlementId) shouldBe recordsBefore
                findExpenseSettlementId(expenseId) shouldBe nextSettlementId
            }
        }

        test("정산중이 아니거나 수령을 확인한 송금이 있으면 409로 거절하고 바꾸지 않는다") {
            // given
            val trip = createTrip()
            val received = insertSettlement(trip.tripId, "IN_PROGRESS")
            insertTransfer(trip.tripId, received, trip.recorderId, trip.adminId, receivedAt = Instant.now())
            insertTransfer(trip.tripId, received, trip.guestId, trip.adminId)
            val targets =
                listOf(received) + listOf("DRAFT", "COMPLETED", "CANCELED").map { insertSettlement(trip.tripId, it) }
            val before = targets.map { findSettlement(it) }

            // when
            val errors =
                targets.map {
                    shouldThrow<BusinessException> { cancelSettlementUseCase.cancel(trip.adminMemberId, trip.tripId, it) }.errorCode
                }

            // then
            assertSoftly {
                errors shouldBe List(targets.size) { SettlementErrorCode.CANCELLATION_NOT_ALLOWED }
                targets.map { findSettlement(it) } shouldBe before
            }
        }

        test("관리자가 아니면 403, 다른 여행의 정산이면 404로 거절한다") {
            // given
            val trip = createTrip()
            val otherTrip = createTrip()
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val otherSettlementId = insertSettlement(otherTrip.tripId, "IN_PROGRESS")

            // when
            val forbidden =
                shouldThrow<BusinessException> { cancelSettlementUseCase.cancel(trip.recorderMemberId, trip.tripId, settlementId) }
            val notFound =
                shouldThrow<BusinessException> { cancelSettlementUseCase.cancel(trip.adminMemberId, trip.tripId, otherSettlementId) }

            // then
            assertSoftly {
                forbidden.errorCode shouldBe CommonErrorCode.FORBIDDEN
                notFound.errorCode shouldBe CommonErrorCode.NOT_FOUND
            }
        }

        test("취소와 수령 확인이 동시에 들어오면 먼저 정산 행을 잠근 요청만 성공한다") {
            listOf(true, false).forEach { cancelFirst ->
                // given
                val trip = createTrip()
                val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
                val transferId = insertTransfer(trip.tripId, settlementId, trip.recorderId, trip.adminId)
                insertTransfer(trip.tripId, settlementId, trip.guestId, trip.adminId)
                val cancel = { cancelSettlementUseCase.cancel(trip.adminMemberId, trip.tripId, settlementId) as Any }
                val receive = { receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, settlementId, transferId) as Any }

                // when
                val (first, second) =
                    inLockQueueOrder(settlementId, if (cancelFirst) cancel else receive, if (cancelFirst) receive else cancel)

                // then
                assertSoftly {
                    first.isSuccess shouldBe true
                    (second.exceptionOrNull() as BusinessException).errorCode shouldBe
                        if (cancelFirst) SettlementErrorCode.RECEIPT_NOT_ALLOWED else SettlementErrorCode.CANCELLATION_NOT_ALLOWED
                    findStatus(settlementId) shouldBe if (cancelFirst) "CANCELED" else "IN_PROGRESS"
                    (findTransfer(transferId)[0] == null) shouldBe cancelFirst
                }
            }
        }
    }

    /** [expenseId]를 정산 준비, 미리보기, 확정 순서로 발행하고 정산 ID를 반환합니다. */
    private fun confirm(
        trip: TripFixture,
        expenseId: Long,
    ): Long {
        val preparation =
            startSettlementPreparationUseCase.start(
                trip.adminMemberId,
                trip.tripId,
                StartSettlementPreparationCommand(listOf(expenseId)),
            )
        val method = SettlementMethod.SINGLE_CURRENCY
        previewSettlementUseCase.preview(trip.adminMemberId, trip.tripId, preparation.settlementId, preparation.lockToken, method)
        confirmSettlementUseCase.confirm(trip.adminMemberId, trip.tripId, preparation.settlementId, preparation.lockToken, method)
        return preparation.settlementId
    }

    private fun insertExpense(
        trip: TripFixture,
        amount: Long,
        payer: Long,
        sharer: Long,
    ): Long {
        val expenseId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, " +
                        "currency, paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, " +
                        "exchange_rate_source, krw_amount, created_at, updated_at) " +
                        "VALUES (?, ?, '숙소', 'EQUAL', ?, 0, ?, 'KRW', '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', ?, now(), now()) RETURNING id",
                    Long::class.java,
                    trip.tripId,
                    UUID.randomUUID(),
                    amount,
                    amount,
                    payer,
                    payer,
                    amount,
                ),
            )
        jdbc.update(
            "INSERT INTO expense_share_amount (expense_id, trip_id, trip_member_id, amount, krw_amount, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, ?, now(), now())",
            expenseId,
            trip.tripId,
            sharer,
            amount,
            amount,
        )
        return expenseId
    }

    private fun findStatus(settlementId: Long): String? =
        jdbc.queryForObject("SELECT status::text FROM settlement WHERE id = ?", String::class.java, settlementId)

    private fun findCanceledAt(settlementId: Long): Timestamp? =
        jdbc.queryForObject("SELECT canceled_at FROM settlement WHERE id = ?", Timestamp::class.java, settlementId)

    private fun findExpenseSettlementId(expenseId: Long): Long? =
        jdbc.queryForList("SELECT settlement_id FROM expense WHERE id = ?", Long::class.javaObjectType, expenseId).single()

    /** 정산의 포함 지출 스냅샷, 부담액 스냅샷과 송금 관계 전체입니다. */
    private fun findRecords(settlementId: Long): List<Any> =
        listOf(
            jdbc.queryForList("SELECT * FROM settlement_expense WHERE settlement_id = ? ORDER BY id", settlementId),
            jdbc.queryForList(
                "SELECT s.* FROM settlement_expense_share s JOIN settlement_expense se ON se.id = s.settlement_expense_id " +
                    "WHERE se.settlement_id = ? ORDER BY s.id",
                settlementId,
            ),
            jdbc.queryForList("SELECT * FROM transfer WHERE settlement_id = ? ORDER BY id", settlementId),
        )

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

    private fun outcome(future: Future<Any>): Result<Any> =
        try {
            Result.success(future.get(20, TimeUnit.SECONDS))
        } catch (exception: ExecutionException) {
            Result.failure(exception.cause ?: exception)
        }

    /** 정산 상태와 수정 시각입니다. */
    private fun findSettlement(settlementId: Long): List<Any?> =
        jdbc
            .query(
                "SELECT status::text, updated_at FROM settlement WHERE id = ?",
                { rs, _ -> listOf(rs.getString(1), rs.getTimestamp(2)) },
                settlementId,
            ).single()

    /** 송금 관계의 수령 확인 시각과 수정 시각입니다. */
    private fun findTransfer(transferId: Long): List<Any?> =
        jdbc
            .query(
                "SELECT received_at, updated_at FROM transfer WHERE id = ?",
                { rs, _ -> listOf(rs.getTimestamp(1), rs.getTimestamp(2)) },
                transferId,
            ).single()

    /** 발행한 정산을 [status]로 넣습니다. `DRAFT`이면 발행 시각을 비웁니다. 수정 시각은 1시간 전으로 둡니다. */
    private fun insertSettlement(
        tripId: Long,
        status: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, status, settlement_method, created_at, updated_at) " +
                    "VALUES (?, ?::settlement_status, 'BY_CURRENCY', ?, now() - interval '1 hour') RETURNING id",
                Long::class.java,
                tripId,
                status,
                if (status == "DRAFT") null else Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS)),
            ),
        )

    /** 원화 10,000원 송금 관계를 넣습니다. 수정 시각은 1시간 전이며, [receivedAt]을 주면 그 시각에 수령을 확인한 송금입니다. */
    private fun insertTransfer(
        tripId: Long,
        settlementId: Long,
        senderTripMemberId: Long,
        receiverTripMemberId: Long,
        receivedAt: Instant? = null,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO transfer (settlement_id, trip_id, sender_trip_member_id, receiver_trip_member_id, currency, amount, " +
                    "received_at, created_at, updated_at) VALUES (?, ?, ?, ?, 'KRW', 10000, ?, now() - interval '1 hour', " +
                    "now() - interval '1 hour') RETURNING id",
                Long::class.java,
                settlementId,
                tripId,
                senderTripMemberId,
                receiverTripMemberId,
                receivedAt?.let { Timestamp.from(it) },
            ),
        )

    /** 관리자, 참여자, 비로그인 참여자, 나간 회원을 넣습니다. */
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
        val leftMemberId = createMember()
        return TripFixture(
            tripId = tripId,
            adminMemberId = adminMemberId,
            adminId = addTripMember(tripId, adminMemberId, "민지", "ADMIN", "MEMBER"),
            recorderMemberId = recorderMemberId,
            recorderId = addTripMember(tripId, recorderMemberId, "지훈", "MEMBER", "MEMBER"),
            guestId = addTripMember(tripId, null, "서연", "MEMBER", "GUEST"),
            leftMemberId = leftMemberId,
            leftId = addTripMember(tripId, leftMemberId, "도윤", "MEMBER", "LEFT"),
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

    private data class TripFixture(
        val tripId: Long,
        val adminMemberId: Long,
        val adminId: Long,
        val recorderMemberId: Long,
        val recorderId: Long,
        val guestId: Long,
        val leftMemberId: Long,
        val leftId: Long,
    )
}
