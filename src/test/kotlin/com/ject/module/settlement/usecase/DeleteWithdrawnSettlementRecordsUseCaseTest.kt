package com.ject.module.settlement.usecase

import com.ject.module.settlement.domain.SettlementBalance
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementTotal
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.convention.TestBean
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class DeleteWithdrawnSettlementRecordsUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var settlementRepository: SettlementRepository

    @Autowired
    private lateinit var deleteWithdrawnSettlementRecordsUseCase: DeleteWithdrawnSettlementRecordsUseCase

    @TestBean(methodName = "fixedClock")
    private lateinit var clock: Clock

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
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM settlement_total WHERE settlement_id IN (SELECT id FROM settlement WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM settlement_balance WHERE settlement_id IN (SELECT id FROM settlement WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { jdbc.update("DELETE FROM member WHERE id = ?", it) }
            memberIds.clear()
        }

        test("탈퇴 뒤 완료된 정산은 탈퇴 회원의 송금 관계와 부담액을 지우고 결제한 포함 지출은 남기며 처음 기록한 삭제 시각을 유지한다") {
            // given
            val tripId = createTrip()
            val withdrawn = addTripMember(tripId, createMember(withdrawnAt = NOW.minusSeconds(DAY)), "WITHDRAWN")
            val admin = addTripMember(tripId, createMember(withdrawnAt = null), "MEMBER")
            val third = addTripMember(tripId, createMember(withdrawnAt = null), "MEMBER")

            val completed = createSettlement(tripId, "COMPLETED", admin)
            val withdrawnExpense = includeExpense(tripId, completed, payer = withdrawn, shares = listOf(withdrawn, admin))
            val adminExpense = includeExpense(tripId, completed, payer = admin, shares = listOf(withdrawn, admin, third))
            saveResult(
                completed,
                "KRW",
                total = 500,
                expenseCount = 2,
                paid = mapOf(withdrawn to 200L, admin to 300L),
                shared = mapOf(withdrawn to 200L, admin to 200L, third to 100L),
            )
            insertTransfer(tripId, completed, sender = admin, receiver = withdrawn)
            val keptTransfer = insertTransfer(tripId, completed, sender = third, receiver = admin)

            val earlier = createSettlement(tripId, "CANCELED", admin)
            insertTransfer(tripId, earlier, sender = withdrawn, receiver = admin)
            val firstDeletedAt = Instant.parse("2026-12-01T00:00:00Z")
            jdbc.update("UPDATE settlement SET records_deleted_at = ? WHERE id = ?", Timestamp.from(firstDeletedAt), earlier)

            // when
            deleteWithdrawnSettlementRecordsUseCase.delete()

            // then
            assertSoftly {
                findShares(tripId) shouldContainExactlyInAnyOrder
                    listOf(withdrawnExpense to admin, adminExpense to admin, adminExpense to third)
                findSnapshotExpenseIds(tripId) shouldContainExactlyInAnyOrder listOf(withdrawnExpense, adminExpense)
                findBalances(completed) shouldContainExactlyInAnyOrder listOf(Triple(admin, 300L, 200L), Triple(third, 0L, 100L))
                findTransferIds(tripId) shouldBe listOf(keptTransfer)
                findRecordsDeletedAt(completed) shouldBe NOW
                findRecordsDeletedAt(earlier) shouldBe firstDeletedAt
            }
        }

        test("완료·취소 정산도 탈퇴 회원이 결제한 포함 지출은 탈퇴일로부터 90일이 지난 것만 지우고 정산 총액과 남은 참여자의 금액은 바꾸지 않는다") {
            // given
            val tripId = createTrip()
            val old = addTripMember(tripId, createMember(withdrawnAt = NOW.minusSeconds(90 * DAY)), "WITHDRAWN")
            val recent = addTripMember(tripId, createMember(withdrawnAt = NOW.minusSeconds(90 * DAY - 1)), "WITHDRAWN")
            val admin = addTripMember(tripId, createMember(withdrawnAt = null), "MEMBER")

            val settlements = listOf("COMPLETED", "CANCELED").map { createSettlement(tripId, it, admin) }
            settlements.forEach { includeExpense(tripId, it, payer = old, shares = listOf(old, admin)) }
            val recentExpenses = settlements.map { includeExpense(tripId, it, payer = recent, shares = listOf(recent, admin)) }
            settlements.forEach {
                saveResult(
                    it,
                    "KRW",
                    total = 400,
                    expenseCount = 2,
                    paid = mapOf(old to 200L, recent to 200L),
                    shared = mapOf(old to 100L, recent to 100L, admin to 200L),
                )
            }

            // when
            deleteWithdrawnSettlementRecordsUseCase.delete()

            // then
            assertSoftly {
                findSnapshotExpenseIds(tripId) shouldContainExactlyInAnyOrder recentExpenses
                findShares(tripId) shouldContainExactlyInAnyOrder recentExpenses.map { it to admin }
                settlements.forEach {
                    findTotal(it) shouldBe (400L to 2)
                    findBalances(it) shouldBe listOf(Triple(admin, 0L, 200L))
                    findRecordsDeletedAt(it) shouldBe NOW
                }
            }
        }

        test("정산중 정산은 탈퇴일로부터 90일이 지난 회원의 기록만 지우고 최근 탈퇴 회원의 기록은 남긴다") {
            // given
            val tripId = createTrip()
            val old = addTripMember(tripId, createMember(withdrawnAt = NOW.minusSeconds(91 * DAY)), "WITHDRAWN")
            val recent = addTripMember(tripId, createMember(withdrawnAt = NOW.minusSeconds(10 * DAY)), "WITHDRAWN")
            val admin = addTripMember(tripId, createMember(withdrawnAt = null), "MEMBER")
            val third = addTripMember(tripId, createMember(withdrawnAt = null), "MEMBER")

            val inProgress = createSettlement(tripId, "IN_PROGRESS", admin)
            includeExpense(tripId, inProgress, payer = old, shares = listOf(old, admin))
            val recentExpense = includeExpense(tripId, inProgress, payer = recent, shares = listOf(old, recent, admin))
            saveResult(
                inProgress,
                "KRW",
                total = 500,
                expenseCount = 2,
                paid = mapOf(old to 200L, recent to 300L),
                shared = mapOf(old to 200L, recent to 100L, admin to 200L),
            )
            insertTransfer(tripId, inProgress, sender = admin, receiver = old)
            val recentTransfer = insertTransfer(tripId, inProgress, sender = admin, receiver = recent)
            val pendingTransfer = insertTransfer(tripId, inProgress, sender = third, receiver = admin)

            val recentOnly = createSettlement(tripId, "IN_PROGRESS", admin)
            val recentOnlyExpense = includeExpense(tripId, recentOnly, payer = recent, shares = listOf(recent, admin))
            saveResult(
                recentOnly,
                "KRW",
                total = 200,
                expenseCount = 1,
                paid = mapOf(recent to 200L),
                shared = mapOf(recent to 100L, admin to 100L),
            )
            val recentOnlyTransfer = insertTransfer(tripId, recentOnly, sender = admin, receiver = recent)

            // when
            deleteWithdrawnSettlementRecordsUseCase.delete()

            // then
            assertSoftly {
                findShares(tripId) shouldContainExactlyInAnyOrder
                    listOf(
                        recentExpense to recent,
                        recentExpense to admin,
                        recentOnlyExpense to recent,
                        recentOnlyExpense to admin,
                    )
                findSnapshotExpenseIds(tripId) shouldContainExactlyInAnyOrder listOf(recentExpense, recentOnlyExpense)
                findTransferIds(tripId) shouldContainExactlyInAnyOrder listOf(recentTransfer, pendingTransfer, recentOnlyTransfer)
                findRecordsDeletedAt(inProgress) shouldBe NOW
                findRecordsDeletedAt(recentOnly) shouldBe null
                findStatus(inProgress) shouldBe "IN_PROGRESS"
            }
        }

        test("관리자 탈퇴로 탈퇴한 비로그인 참여자는 참여 정보의 수정 시각을 탈퇴 시각으로 보고 90일이 지난 기록만 지운다") {
            // given
            val tripId = createTrip()
            val oldGuest = addWithdrawnGuest(tripId, withdrawnAt = NOW.minusSeconds(91 * DAY))
            val recentGuest = addWithdrawnGuest(tripId, withdrawnAt = NOW.minusSeconds(10 * DAY))
            val admin = addTripMember(tripId, createMember(withdrawnAt = null), "MEMBER")
            val third = addTripMember(tripId, createMember(withdrawnAt = null), "MEMBER")

            val inProgress = createSettlement(tripId, "IN_PROGRESS", admin)
            includeExpense(tripId, inProgress, payer = oldGuest, shares = listOf(oldGuest, admin))
            val recentExpense = includeExpense(tripId, inProgress, payer = recentGuest, shares = listOf(oldGuest, recentGuest, admin))
            saveResult(
                inProgress,
                "KRW",
                total = 500,
                expenseCount = 2,
                paid = mapOf(oldGuest to 200L, recentGuest to 300L),
                shared = mapOf(oldGuest to 200L, recentGuest to 100L, admin to 200L),
            )
            insertTransfer(tripId, inProgress, sender = admin, receiver = oldGuest)
            val recentTransfer = insertTransfer(tripId, inProgress, sender = admin, receiver = recentGuest)
            val pendingTransfer = insertTransfer(tripId, inProgress, sender = third, receiver = admin)

            // when
            deleteWithdrawnSettlementRecordsUseCase.delete()

            // then
            assertSoftly {
                findShares(tripId) shouldContainExactlyInAnyOrder listOf(recentExpense to recentGuest, recentExpense to admin)
                findSnapshotExpenseIds(tripId) shouldContainExactlyInAnyOrder listOf(recentExpense)
                findTransferIds(tripId) shouldContainExactlyInAnyOrder listOf(recentTransfer, pendingTransfer)
                findRecordsDeletedAt(inProgress) shouldBe NOW
                findStatus(inProgress) shouldBe "IN_PROGRESS"
            }
        }

        test("90일이 지난 회원의 기록을 지워 확인할 송금이 남지 않은 정산중 정산은 완료하고 남은 탈퇴 회원의 송금 관계와 부담액도 지운다") {
            // given
            val tripId = createTrip()
            val old = addTripMember(tripId, createMember(withdrawnAt = NOW.minusSeconds(91 * DAY)), "WITHDRAWN")
            val recent = addTripMember(tripId, createMember(withdrawnAt = NOW.minusSeconds(10 * DAY)), "WITHDRAWN")
            val receiver = addTripMember(tripId, createMember(withdrawnAt = null), "MEMBER")
            val sender = addTripMember(tripId, createMember(withdrawnAt = null), "MEMBER")

            val inProgress = createSettlement(tripId, "IN_PROGRESS", receiver)
            val recentExpense = includeExpense(tripId, inProgress, payer = recent, shares = listOf(recent, receiver))
            val receiverExpense = includeExpense(tripId, inProgress, payer = receiver, shares = listOf(receiver, sender))
            saveResult(
                inProgress,
                "KRW",
                total = 400,
                expenseCount = 2,
                paid = mapOf(recent to 200L, receiver to 200L),
                shared = mapOf(recent to 100L, receiver to 200L, sender to 100L),
            )
            insertTransfer(tripId, inProgress, sender = old, receiver = receiver)
            val receivedTransfer =
                insertTransfer(tripId, inProgress, sender = sender, receiver = receiver, receivedAt = NOW.minusSeconds(DAY))

            // when
            deleteWithdrawnSettlementRecordsUseCase.delete()

            // then
            assertSoftly {
                findStatus(inProgress) shouldBe "COMPLETED"
                findShares(tripId) shouldContainExactlyInAnyOrder
                    listOf(recentExpense to receiver, receiverExpense to receiver, receiverExpense to sender)
                findSnapshotExpenseIds(tripId) shouldContainExactlyInAnyOrder listOf(recentExpense, receiverExpense)
                findTransferIds(tripId) shouldBe listOf(receivedTransfer)
                findRecordsDeletedAt(inProgress) shouldBe NOW
            }
        }
    }

    private fun createMember(withdrawnAt: Instant?): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, withdrawn_at, created_at, updated_at) " +
                        "VALUES ('GOOGLE', ?::member_status, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    if (withdrawnAt == null) "ACTIVE" else "WITHDRAWN",
                    withdrawnAt?.let { Timestamp.from(it) },
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun createTrip(): Long {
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
        return tripId
    }

    private fun addTripMember(
        tripId: Long,
        memberId: Long,
        status: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, ?, 'MEMBER'::trip_member_role, ?::trip_member_status, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                memberId,
                if (status == "WITHDRAWN") null else "참여자$memberId".take(10),
                status,
            ),
        )

    /** 관리자 탈퇴로 탈퇴한 비로그인 참여자를 넣습니다. 탈퇴 시각은 참여 정보의 수정 시각에 남습니다. */
    private fun addWithdrawnGuest(
        tripId: Long,
        withdrawnAt: Instant,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, NULL, NULL, 'MEMBER'::trip_member_role, 'WITHDRAWN'::trip_member_status, now(), ?) RETURNING id",
                Long::class.java,
                tripId,
                Timestamp.from(withdrawnAt),
            ),
        )

    private fun createSettlement(
        tripId: Long,
        status: String,
        adminTripMemberId: Long,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, status, settlement_method, settlement_currency, preparation_lock_owner_trip_member_id, " +
                    "created_at, updated_at) VALUES (?, ?::settlement_status, 'SINGLE_CURRENCY', 'KRW', ?, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                status,
                adminTripMemberId,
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

    /** [payer]가 결제하고 [shares]가 100원씩 부담한 지출을 넣고, 확정할 때처럼 정산의 포함 지출과 부담액 스냅샷으로 복사합니다. */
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

    private fun insertTransfer(
        tripId: Long,
        settlementId: Long,
        sender: Long,
        receiver: Long,
        receivedAt: Instant? = null,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO transfer (settlement_id, trip_id, sender_trip_member_id, receiver_trip_member_id, currency, amount, " +
                    "received_at, created_at, updated_at) VALUES (?, ?, ?, ?, 'KRW', 100, ?, now(), now()) RETURNING id",
                Long::class.java,
                settlementId,
                tripId,
                sender,
                receiver,
                receivedAt?.let { Timestamp.from(it) },
            ),
        )

    /** 여행의 부담액 스냅샷을 (지출 ID, 부담자) 쌍으로 조회합니다. */
    private fun findShares(tripId: Long): List<Pair<Long, Long>> =
        jdbc.query(
            "SELECT se.expense_id, sh.trip_member_id FROM settlement_expense_share sh " +
                "JOIN settlement_expense se ON se.id = sh.settlement_expense_id WHERE se.trip_id = ?",
            { rs, _ -> rs.getLong("expense_id") to rs.getLong("trip_member_id") },
            tripId,
        )

    private fun findSnapshotExpenseIds(tripId: Long): List<Long?> =
        jdbc.queryForList("SELECT expense_id FROM settlement_expense WHERE trip_id = ?", Long::class.java, tripId)

    /** 정산 총액과 포함 지출 건수입니다. */
    private fun findTotal(settlementId: Long): Pair<Long, Int>? =
        jdbc.queryForObject(
            "SELECT amount, expense_count FROM settlement_total WHERE settlement_id = ?",
            { rs, _ -> rs.getLong("amount") to rs.getInt("expense_count") },
            settlementId,
        )

    /** 참여자별 (여행 참여자 ID, 결제액, 부담액)입니다. */
    private fun findBalances(settlementId: Long): List<Triple<Long, Long, Long>> =
        jdbc.query(
            "SELECT trip_member_id, paid_amount, share_amount FROM settlement_balance WHERE settlement_id = ?",
            { rs, _ -> Triple(rs.getLong("trip_member_id"), rs.getLong("paid_amount"), rs.getLong("share_amount")) },
            settlementId,
        )

    private fun findTransferIds(tripId: Long): List<Long?> =
        jdbc.queryForList("SELECT id FROM transfer WHERE trip_id = ?", Long::class.java, tripId)

    private fun findStatus(settlementId: Long): String? =
        jdbc.queryForObject("SELECT status::text FROM settlement WHERE id = ?", String::class.java, settlementId)

    private fun findRecordsDeletedAt(settlementId: Long): Instant? =
        jdbc.queryForObject("SELECT records_deleted_at FROM settlement WHERE id = ?", Timestamp::class.java, settlementId)?.toInstant()

    companion object {
        private val NOW: Instant = Instant.parse("2026-12-10T03:50:00+09:00")
        private const val DAY = 24 * 60 * 60L

        @JvmStatic
        fun fixedClock(): Clock = Clock.fixed(NOW, ZoneOffset.UTC)
    }
}
