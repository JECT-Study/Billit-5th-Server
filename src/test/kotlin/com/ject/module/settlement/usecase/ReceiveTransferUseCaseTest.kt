package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.settlement.domain.ReceiptConfirmationResult
import com.ject.module.settlement.domain.SettlementBalance
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.SettlementTotal
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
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

class ReceiveTransferUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var settlementRepository: SettlementRepository

    @Autowired
    private lateinit var receiveTransferUseCase: ReceiveTransferUseCase

    @Autowired
    private lateinit var getSettlementStatementUseCase: GetSettlementStatementUseCase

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

        test("수령인이 확인하지 않은 송금을 확인하면 수령 확인 시각을 기록하고, 확인할 송금이 남았으면 IN_PROGRESS로 둔다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val transferId = insertTransfer(trip.tripId, settlementId, trip.recorderId, trip.adminId)
            val remainingId = insertTransfer(trip.tripId, settlementId, trip.guestId, trip.adminId)
            val settlementBefore = findSettlement(settlementId)

            // when
            val result = receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, settlementId, transferId)

            // then
            assertSoftly {
                result shouldBe ReceiptConfirmationResult(transferId, result.receivedAt, settlementId, SettlementStatus.IN_PROGRESS)
                findTransfer(transferId) shouldBe listOf(Timestamp.from(result.receivedAt), Timestamp.from(result.receivedAt))
                findTransfer(remainingId)[0] shouldBe null
                findSettlement(settlementId) shouldBe settlementBefore
            }
        }

        test("확인할 수 있는 마지막 송금을 확인하면 같은 트랜잭션에서 COMPLETED로 바꾼다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val earlierReceivedAt = Instant.parse("2026-11-06T03:00:00Z")
            insertTransfer(trip.tripId, settlementId, trip.guestId, trip.adminId, receivedAt = earlierReceivedAt)
            val transferId = insertTransfer(trip.tripId, settlementId, trip.recorderId, trip.adminId)

            // when
            val result = receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, settlementId, transferId)

            // then
            assertSoftly {
                result.status shouldBe SettlementStatus.COMPLETED
                findTransfer(transferId)[0] shouldBe Timestamp.from(result.receivedAt)
                findSettlement(settlementId) shouldBe listOf("COMPLETED", Timestamp.from(result.receivedAt))
                findRecordsDeletedAt(settlementId) shouldBe null
            }
        }

        test("수령인이 나갔거나 탈퇴한 미확인 송금만 남으면 나머지를 모두 확인한 시점에 COMPLETED로 바꾼다") {
            // given
            val trip = createTrip()
            val withdrawnId = addTripMember(trip.tripId, createMember(), "하준", "MEMBER", "WITHDRAWN")
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val leftReceiverTransferId = insertTransfer(trip.tripId, settlementId, trip.adminId, trip.leftId)
            val withdrawnReceiverTransferId = insertTransfer(trip.tripId, settlementId, trip.guestId, withdrawnId)
            val transferId = insertTransfer(trip.tripId, settlementId, trip.recorderId, trip.adminId)

            // when
            val result = receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, settlementId, transferId)

            // then
            assertSoftly {
                result.status shouldBe SettlementStatus.COMPLETED
                findSettlement(settlementId)[0] shouldBe "COMPLETED"
                findTransfer(leftReceiverTransferId)[0] shouldBe null
                findTransferIds(trip.tripId) shouldContainExactlyInAnyOrder listOf(leftReceiverTransferId, transferId)
            }
        }

        test("탈퇴 회원이 있는 정산을 완료하면 같은 요청에서 탈퇴 회원의 송금 관계와 부담액을 지우고 결제한 지출은 정산서에 남긴다") {
            // given
            val trip = createTrip()
            val withdrawnId = addTripMember(trip.tripId, createMember(), "하준", "MEMBER", "WITHDRAWN")
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val withdrawnExpenseId =
                includeExpense(trip.tripId, settlementId, payer = withdrawnId, shares = listOf(withdrawnId, trip.adminId))
            val adminExpenseId = includeExpense(trip.tripId, settlementId, payer = trip.adminId, shares = listOf(trip.adminId, withdrawnId))
            saveResult(
                settlementId,
                "KRW",
                total = 400,
                expenseCount = 2,
                paid = mapOf(withdrawnId to 200L, trip.adminId to 200L),
                shared = mapOf(withdrawnId to 200L, trip.adminId to 200L),
            )
            insertTransfer(trip.tripId, settlementId, trip.adminId, withdrawnId)
            val transferId = insertTransfer(trip.tripId, settlementId, trip.recorderId, trip.adminId)

            // when
            val result = receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, settlementId, transferId)
            val statement = getSettlementStatementUseCase.get(trip.adminMemberId, trip.tripId, settlementId, trip.adminId)

            // then
            assertSoftly {
                result.status shouldBe SettlementStatus.COMPLETED
                findTransferIds(trip.tripId) shouldBe listOf(transferId)
                findShares(trip.tripId) shouldContainExactlyInAnyOrder
                    listOf(withdrawnExpenseId to trip.adminId, adminExpenseId to trip.adminId)
                findRecordsDeletedAt(settlementId) shouldBe result.receivedAt
                statement.expenses.map { it.expenseId } shouldBe listOf(withdrawnExpenseId, adminExpenseId)
                statement.transfers.map { it.transferId } shouldBe listOf(transferId)
            }
        }

        test("송금인이 탈퇴했어도 참여 중인 수령인은 수령을 확인한다") {
            // given
            val trip = createTrip()
            val withdrawnId = addTripMember(trip.tripId, createMember(), "하준", "MEMBER", "WITHDRAWN")
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val transferId = insertTransfer(trip.tripId, settlementId, withdrawnId, trip.adminId)
            insertTransfer(trip.tripId, settlementId, trip.guestId, trip.adminId)

            // when
            val result = receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, settlementId, transferId)

            // then
            assertSoftly {
                result.status shouldBe SettlementStatus.IN_PROGRESS
                findTransfer(transferId)[0] shouldBe Timestamp.from(result.receivedAt)
            }
        }

        test("관리자가 탈퇴해 여행이 삭제됐어도 수령인은 정산중인 정산의 수령을 확인한다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val transferId = insertTransfer(trip.tripId, settlementId, trip.guestId, trip.recorderId)
            jdbc.update("UPDATE trip_member SET status = 'WITHDRAWN' WHERE id = ?", trip.adminId)
            jdbc.update("UPDATE trip SET deleted_at = now() WHERE id = ?", trip.tripId)

            // when
            val result = receiveTransferUseCase.receive(trip.recorderMemberId, trip.tripId, settlementId, transferId)

            // then
            assertSoftly {
                result.status shouldBe SettlementStatus.COMPLETED
                findTransfer(transferId)[0] shouldBe Timestamp.from(result.receivedAt)
                findSettlement(settlementId) shouldBe listOf("COMPLETED", Timestamp.from(result.receivedAt))
            }
        }

        test("탈퇴한 수령인이 요청하면 409로 거절하고 기록하지 않는다") {
            // given
            val trip = createTrip()
            val withdrawnMemberId = createMember()
            val withdrawnId = addTripMember(trip.tripId, withdrawnMemberId, "하준", "MEMBER", "WITHDRAWN")
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val transferId = insertTransfer(trip.tripId, settlementId, trip.recorderId, withdrawnId)

            // when
            val failure =
                shouldThrow<BusinessException> {
                    receiveTransferUseCase.receive(withdrawnMemberId, trip.tripId, settlementId, transferId)
                }

            // then
            assertSoftly {
                failure.errorCode shouldBe SettlementErrorCode.RECEIPT_NOT_ALLOWED
                findTransfer(transferId)[0] shouldBe null
                findSettlement(settlementId)[0] shouldBe "IN_PROGRESS"
            }
        }

        test("정산 행을 잠근 탈퇴가 수령인을 WITHDRAWN으로 바꾸고 커밋하면 기다리던 수령 확인은 409로 거절한다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val transferId = insertTransfer(trip.tripId, settlementId, trip.guestId, trip.recorderId)
            val executor = Executors.newSingleThreadExecutor()

            // when
            val outcome =
                try {
                    val future =
                        dataSource.connection.use { connection ->
                            connection.autoCommit = false
                            connection.createStatement().use {
                                it.execute("SELECT id FROM settlement WHERE id = $settlementId FOR UPDATE")
                                it.execute("UPDATE trip_member SET status = 'WITHDRAWN' WHERE id = ${trip.recorderId}")
                            }
                            val submitted =
                                executor.submit(
                                    Callable<Any> {
                                        receiveTransferUseCase.receive(trip.recorderMemberId, trip.tripId, settlementId, transferId)
                                    },
                                )
                            awaitLockWaiters(connection)
                            connection.commit()
                            submitted
                        }
                    outcome(future)
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                (outcome.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.RECEIPT_NOT_ALLOWED
                findTransfer(transferId)[0] shouldBe null
                findSettlement(settlementId)[0] shouldBe "IN_PROGRESS"
            }
        }

        test("관리자나 송금인처럼 수령인이 아닌 참여자, 여행 참여자가 아닌 회원이 요청하면 403으로 거절하고 기록하지 않는다") {
            // given
            val trip = createTrip()
            val receiverMemberId = createMember()
            val receiverId = addTripMember(trip.tripId, receiverMemberId, "유나", "MEMBER", "MEMBER")
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val transferId = insertTransfer(trip.tripId, settlementId, trip.recorderId, receiverId)
            val outsiderMemberId = createMember()

            // when
            val failures =
                listOf(trip.adminMemberId, trip.recorderMemberId, outsiderMemberId).map { memberId ->
                    shouldThrow<BusinessException> { receiveTransferUseCase.receive(memberId, trip.tripId, settlementId, transferId) }
                }

            // then
            assertSoftly {
                failures.map { it.errorCode } shouldBe List(3) { CommonErrorCode.FORBIDDEN }
                findTransfer(transferId)[0] shouldBe null
                findSettlement(settlementId)[0] shouldBe "IN_PROGRESS"
            }
        }

        test("여행이나 정산이나 송금이 없거나 다른 여행의 정산이거나 다른 정산의 송금이면 404로 거절한다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val transferId = insertTransfer(trip.tripId, settlementId, trip.recorderId, trip.adminId)
            val otherSettlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val otherSettlementTransferId = insertTransfer(trip.tripId, otherSettlementId, trip.recorderId, trip.adminId)
            val otherTrip = createTrip()
            val otherTripSettlementId = insertSettlement(otherTrip.tripId, "IN_PROGRESS")
            val otherTripTransferId = insertTransfer(otherTrip.tripId, otherTripSettlementId, otherTrip.recorderId, otherTrip.adminId)

            // when
            val failures =
                listOf(
                    Triple(Long.MAX_VALUE, settlementId, transferId),
                    Triple(trip.tripId, Long.MAX_VALUE, transferId),
                    Triple(trip.tripId, otherTripSettlementId, otherTripTransferId),
                    Triple(trip.tripId, settlementId, Long.MAX_VALUE),
                    Triple(trip.tripId, settlementId, otherSettlementTransferId),
                ).map { (tripId, targetSettlementId, targetTransferId) ->
                    shouldThrow<BusinessException> {
                        receiveTransferUseCase.receive(trip.adminMemberId, tripId, targetSettlementId, targetTransferId)
                    }
                }

            // then
            assertSoftly {
                failures.map { it.errorCode } shouldBe List(5) { CommonErrorCode.NOT_FOUND }
                listOf(transferId, otherSettlementTransferId, otherTripTransferId).map { findTransfer(it)[0] } shouldBe List(3) { null }
            }
        }

        test("여행을 나간 수령인이 요청하면 409로 거절하고 기록하지 않는다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val transferId = insertTransfer(trip.tripId, settlementId, trip.recorderId, trip.leftId)

            // when
            val failure =
                shouldThrow<BusinessException> {
                    receiveTransferUseCase.receive(trip.leftMemberId, trip.tripId, settlementId, transferId)
                }

            // then
            assertSoftly {
                failure.errorCode shouldBe SettlementErrorCode.RECEIPT_NOT_ALLOWED
                findTransfer(transferId)[0] shouldBe null
                findSettlement(settlementId)[0] shouldBe "IN_PROGRESS"
            }
        }

        test("정산이 IN_PROGRESS가 아니면(준비 중, 완료, 취소) 409로 거절하고 기록하지 않는다") {
            // given
            val trip = createTrip()
            val transferIds =
                listOf("DRAFT", "COMPLETED", "CANCELED").associateWith { status ->
                    val settlementId = insertSettlement(trip.tripId, status)
                    settlementId to insertTransfer(trip.tripId, settlementId, trip.recorderId, trip.adminId)
                }

            // when
            val failures =
                transferIds.mapValues { (_, ids) ->
                    shouldThrow<BusinessException> {
                        receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, ids.first, ids.second)
                    }.errorCode
                }

            // then
            assertSoftly {
                failures shouldBe transferIds.mapValues { SettlementErrorCode.RECEIPT_NOT_ALLOWED }
                transferIds.mapValues { (_, ids) -> findTransfer(ids.second)[0] } shouldBe transferIds.mapValues { null }
                transferIds.mapValues { (_, ids) -> findSettlement(ids.first)[0] } shouldBe transferIds.mapValues { it.key }
            }
        }

        test("이미 수령을 확인한 송금을 다시 요청하면 409로 응답하고 수령 확인 시각을 바꾸지 않는다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val transferId = insertTransfer(trip.tripId, settlementId, trip.recorderId, trip.adminId)
            insertTransfer(trip.tripId, settlementId, trip.guestId, trip.adminId)
            val first = receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, settlementId, transferId)

            // when
            val failure =
                shouldThrow<BusinessException> {
                    receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, settlementId, transferId)
                }

            // then
            assertSoftly {
                failure.errorCode shouldBe SettlementErrorCode.RECEIPT_NOT_ALLOWED
                findTransfer(transferId) shouldBe listOf(Timestamp.from(first.receivedAt), Timestamp.from(first.receivedAt))
                findSettlement(settlementId)[0] shouldBe "IN_PROGRESS"
            }
        }

        test("같은 송금의 수령 확인 두 건이 겹치면 한 건만 반영하고 수령 확인 시각이 한 번만 기록된다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val transferId = insertTransfer(trip.tripId, settlementId, trip.recorderId, trip.adminId)
            insertTransfer(trip.tripId, settlementId, trip.guestId, trip.adminId)

            // when
            val (first, second) =
                inLockQueueOrder(
                    settlementId,
                    { receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, settlementId, transferId) },
                    { receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, settlementId, transferId) },
                )

            // then
            val received = first.getOrThrow() as ReceiptConfirmationResult
            assertSoftly {
                (second.exceptionOrNull() as BusinessException).errorCode shouldBe SettlementErrorCode.RECEIPT_NOT_ALLOWED
                findTransfer(transferId)[0] shouldBe Timestamp.from(received.receivedAt)
                findSettlement(settlementId)[0] shouldBe "IN_PROGRESS"
            }
        }

        test("마지막 두 송금의 수령 확인이 겹치면 둘 다 기록하고 정산은 한 번만 COMPLETED로 바뀐다") {
            // given
            val trip = createTrip()
            val settlementId = insertSettlement(trip.tripId, "IN_PROGRESS")
            val firstTransferId = insertTransfer(trip.tripId, settlementId, trip.recorderId, trip.adminId)
            val secondTransferId = insertTransfer(trip.tripId, settlementId, trip.guestId, trip.adminId)

            // when
            val (first, second) =
                inLockQueueOrder(
                    settlementId,
                    { receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, settlementId, firstTransferId) },
                    { receiveTransferUseCase.receive(trip.adminMemberId, trip.tripId, settlementId, secondTransferId) },
                )

            // then
            val firstResult = first.getOrThrow() as ReceiptConfirmationResult
            val secondResult = second.getOrThrow() as ReceiptConfirmationResult
            assertSoftly {
                firstResult.status shouldBe SettlementStatus.IN_PROGRESS
                secondResult.status shouldBe SettlementStatus.COMPLETED
                findTransfer(firstTransferId)[0] shouldBe Timestamp.from(firstResult.receivedAt)
                findTransfer(secondTransferId)[0] shouldBe Timestamp.from(secondResult.receivedAt)
                findSettlement(settlementId) shouldBe listOf("COMPLETED", Timestamp.from(secondResult.receivedAt))
            }
        }
    }

    /**
     * 다른 트랜잭션에서 정산 행을 잠근 채 [first]가 그 잠금을 기다리게 한 뒤 [second]도 기다리게 하고 커밋합니다.
     * PostgreSQL은 같은 행을 기다린 순서대로 잠금을 넘기므로 [first]가 먼저 끝난 뒤 [second]가 실행됩니다.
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

    private fun findTransferIds(tripId: Long): List<Long?> =
        jdbc.queryForList("SELECT id FROM transfer WHERE trip_id = ?", Long::class.java, tripId)

    /** 여행의 부담액 스냅샷을 (지출 ID, 부담자) 쌍으로 조회합니다. */
    private fun findShares(tripId: Long): List<Pair<Long, Long>> =
        jdbc.query(
            "SELECT se.expense_id, sh.trip_member_id FROM settlement_expense_share sh " +
                "JOIN settlement_expense se ON se.id = sh.settlement_expense_id WHERE se.trip_id = ?",
            { rs, _ -> rs.getLong("expense_id") to rs.getLong("trip_member_id") },
            tripId,
        )

    private fun findRecordsDeletedAt(settlementId: Long): Instant? =
        jdbc.queryForObject("SELECT records_deleted_at FROM settlement WHERE id = ?", Timestamp::class.java, settlementId)?.toInstant()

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

    /** [payer]가 결제하고 [shares]가 100원씩 부담한 원화 지출을 넣고, 확정할 때처럼 정산의 포함 지출과 부담액 스냅샷으로 복사합니다. */
    private fun includeExpense(
        tripId: Long,
        settlementId: Long,
        payer: Long,
        shares: List<Long>,
    ): Long {
        val amount = 100L * shares.size
        val expenseId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, " +
                        "currency, paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, " +
                        "exchange_rate_source, krw_amount, settlement_id, created_at, updated_at) " +
                        "VALUES (?, ?, '식사', 'EQUAL', ?, 0, ?, 'KRW', '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', ?, ?, now(), now()) " +
                        "RETURNING id",
                    Long::class.java,
                    tripId,
                    UUID.randomUUID(),
                    amount,
                    amount,
                    payer,
                    payer,
                    amount,
                    settlementId,
                ),
            )
        val settlementExpenseId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO settlement_expense (settlement_id, trip_id, expense_id, name, paid_date, payment_method, " +
                        "payer_trip_member_id, currency, amount, exchange_rate, krw_amount, created_at, updated_at) " +
                        "SELECT ?, trip_id, id, name, paid_date, payment_method, payer_trip_member_id, currency, amount, exchange_rate, " +
                        "krw_amount, now(), now() FROM expense WHERE id = ? RETURNING id",
                    Long::class.java,
                    settlementId,
                    expenseId,
                ),
            )
        shares.forEach {
            jdbc.update(
                "INSERT INTO settlement_expense_share (settlement_expense_id, trip_member_id, amount, krw_amount) VALUES (?, ?, 100, 100)",
                settlementExpenseId,
                it,
            )
        }
        return expenseId
    }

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
