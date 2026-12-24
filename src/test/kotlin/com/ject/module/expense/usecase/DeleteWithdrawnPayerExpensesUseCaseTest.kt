package com.ject.module.expense.usecase

import com.ject.module.settlement.presentation.WithdrawnSettlementRecordCleanupScheduler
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

class DeleteWithdrawnPayerExpensesUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var deleteWithdrawnPayerExpensesUseCase: DeleteWithdrawnPayerExpensesUseCase

    @Autowired
    private lateinit var cleanupScheduler: WithdrawnSettlementRecordCleanupScheduler

    @Autowired
    private lateinit var listExpensesUseCase: ListExpensesUseCase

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
                jdbc.update("DELETE FROM expense_share_amount WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense_item_member WHERE expense_id IN (SELECT id FROM expense WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM expense_item WHERE expense_id IN (SELECT id FROM expense WHERE trip_id = ?)", id)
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

        test("탈퇴일로부터 90일이 지난 결제자의 지출은 정산의 포함 지출, 지출 등록 알림과 함께 지우고 목록에서 빼며 삭제 표시를 남긴다") {
            // given
            val tripId = createTrip()
            val adminMemberId = createMember(withdrawnAt = null)
            val admin = addTripMember(tripId, adminMemberId, "MEMBER")
            val old = addTripMember(tripId, createMember(withdrawnAt = NOW.minusSeconds(90 * DAY)), "WITHDRAWN")
            val recent = addTripMember(tripId, createMember(withdrawnAt = NOW.minusSeconds(89 * DAY)), "WITHDRAWN")

            val completed = createSettlement(tripId, "COMPLETED", admin)
            val oldSettled = insertExpense(tripId, payer = old, shares = listOf(old, admin), settlementId = completed)
            insertSnapshot(completed, oldSettled)
            val oldUnsettled = insertExpense(tripId, payer = old, shares = listOf(old, admin))
            val draft = createSettlement(tripId, "DRAFT", admin)
            val oldInDraft = insertExpense(tripId, payer = old, shares = listOf(admin), settlementId = draft)
            val recentExpense = insertExpense(tripId, payer = recent, shares = listOf(recent, admin))
            val adminExpense = insertExpense(tripId, payer = admin, shares = listOf(old, admin))
            jdbc.update(
                "INSERT INTO notification (member_id, type, trip_id, actor_trip_member_id, expense_id, created_at) " +
                    "VALUES (?, 'EXPENSE_CREATED', ?, ?, ?, now())",
                adminMemberId,
                tripId,
                old,
                oldUnsettled,
            )

            // when
            cleanupScheduler.deleteExpired()

            // then
            val list = listExpensesUseCase.list(adminMemberId, tripId, null, null, page = 0, size = 20)
            assertSoftly {
                findExpenseIds(tripId) shouldContainExactlyInAnyOrder listOf(oldInDraft, recentExpense, adminExpense)
                listOf(oldSettled, oldUnsettled).map { countChildren(it) } shouldBe listOf(0, 0)
                countChildren(recentExpense) shouldBe 5
                countChildren(adminExpense) shouldBe 5
                list.items.map { it.expenseId } shouldContainExactlyInAnyOrder listOf(oldInDraft, recentExpense, adminExpense)
                list.hasDeletedRecords shouldBe true
                findRecordsDeletedAt(tripId) shouldBe NOW
                jdbc.queryForObject("SELECT count(*) FROM notification WHERE expense_id = ?", Long::class.java, oldUnsettled) shouldBe 0
            }
        }

        test("관리자 탈퇴로 탈퇴한 비로그인 결제자는 참여 정보의 수정 시각을 탈퇴 시각으로 보고 90일이 지난 지출만 지운다") {
            // given
            val tripId = createTrip()
            val admin = addTripMember(tripId, createMember(withdrawnAt = null), "MEMBER")
            val oldGuest = addWithdrawnGuest(tripId, withdrawnAt = NOW.minusSeconds(90 * DAY))
            val recentGuest = addWithdrawnGuest(tripId, withdrawnAt = NOW.minusSeconds(89 * DAY))
            val oldExpense = insertExpense(tripId, payer = oldGuest, shares = listOf(oldGuest, admin))
            val recentExpense = insertExpense(tripId, payer = recentGuest, shares = listOf(recentGuest, admin))

            // when
            deleteWithdrawnPayerExpensesUseCase.delete()

            // then
            assertSoftly {
                findExpenseIds(tripId) shouldContainExactlyInAnyOrder listOf(recentExpense)
                countChildren(oldExpense) shouldBe 0
                countChildren(recentExpense) shouldBe 5
                findRecordsDeletedAt(tripId) shouldBe NOW
            }
        }

        test("완료된 정산이 점유한 탈퇴 결제자의 지출은 품목만 지우고 다른 지출과 정산중 지출은 그대로 둔다") {
            // given
            val tripId = createTrip()
            val adminMemberId = createMember(withdrawnAt = null)
            val admin = addTripMember(tripId, adminMemberId, "MEMBER")
            val recent = addTripMember(tripId, createMember(withdrawnAt = NOW.minusSeconds(DAY)), "WITHDRAWN")

            val completed = createSettlement(tripId, "COMPLETED", admin)
            val settled = insertExpense(tripId, payer = recent, shares = listOf(recent, admin), settlementId = completed)
            val adminSettled = insertExpense(tripId, payer = admin, shares = listOf(recent, admin), settlementId = completed)
            val inProgress = createSettlement(tripId, "IN_PROGRESS", admin)
            val unsettled = insertExpense(tripId, payer = recent, shares = listOf(recent, admin), settlementId = inProgress)

            // when
            deleteWithdrawnPayerExpensesUseCase.delete()

            // then
            val list = listExpensesUseCase.list(adminMemberId, tripId, null, null, page = 0, size = 20)
            assertSoftly {
                findExpenseIds(tripId) shouldContainExactlyInAnyOrder listOf(settled, adminSettled, unsettled)
                countRows("expense_item", settled) shouldBe 0
                countRows("expense_item_member", settled) shouldBe 0
                countRows("expense_share_amount", settled) shouldBe 2
                countChildren(adminSettled) shouldBe 5
                countChildren(unsettled) shouldBe 5
                list.hasDeletedRecords shouldBe false
                findRecordsDeletedAt(tripId) shouldBe null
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

    /** [payer]가 결제하고 [shares]가 100원씩 부담한 품목별 지출을 품목 하나와 함께 넣습니다. 하위 행은 부담자마다 부담액, 품목 부담자가 하나씩이고 품목이 하나입니다. */
    private fun insertExpense(
        tripId: Long,
        payer: Long,
        shares: List<Long>,
        settlementId: Long? = null,
    ): Long {
        val amount = 100L * shares.size
        val expenseId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, " +
                        "currency, paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, " +
                        "exchange_rate_source, krw_amount, settlement_id, created_at, updated_at) " +
                        "VALUES (?, ?, '식사', 'ITEM', ?, 0, ?, 'KRW', '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', ?, ?, now(), now()) " +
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
        val itemId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO expense_item (expense_id, name, amount, sort_order, created_at, updated_at) " +
                        "VALUES (?, '피자', ?, 0, now(), now()) RETURNING id",
                    Long::class.java,
                    expenseId,
                    amount,
                ),
            )
        shares.forEach {
            jdbc.update(
                "INSERT INTO expense_share_amount (expense_id, trip_id, trip_member_id, amount, krw_amount, created_at, updated_at) " +
                    "VALUES (?, ?, ?, 100, 100, now(), now())",
                expenseId,
                tripId,
                it,
            )
            jdbc.update(
                "INSERT INTO expense_item_member (expense_item_id, expense_id, trip_member_id, created_at, updated_at) " +
                    "VALUES (?, ?, ?, now(), now())",
                itemId,
                expenseId,
                it,
            )
        }
        return expenseId
    }

    /** 확정할 때처럼 지출을 정산의 포함 지출로 복사합니다. */
    private fun insertSnapshot(
        settlementId: Long,
        expenseId: Long,
    ) {
        jdbc.update(
            "INSERT INTO settlement_expense (settlement_id, trip_id, expense_id, name, paid_date, payment_method, " +
                "payer_trip_member_id, currency, amount, exchange_rate, krw_amount, created_at, updated_at) " +
                "SELECT ?, trip_id, id, name, paid_date, payment_method, payer_trip_member_id, currency, amount, exchange_rate, " +
                "krw_amount, now(), now() FROM expense WHERE id = ?",
            settlementId,
            expenseId,
        )
    }

    private fun findExpenseIds(tripId: Long): List<Long?> =
        jdbc.queryForList("SELECT id FROM expense WHERE trip_id = ?", Long::class.java, tripId)

    private fun countRows(
        table: String,
        expenseId: Long,
    ): Int = checkNotNull(jdbc.queryForObject("SELECT count(*) FROM $table WHERE expense_id = ?", Int::class.java, expenseId))

    /** 지출의 품목, 품목 부담자와 부담액 행 수를 더합니다. */
    private fun countChildren(expenseId: Long): Int =
        listOf("expense_item", "expense_item_member", "expense_share_amount").sumOf { countRows(it, expenseId) }

    private fun findRecordsDeletedAt(tripId: Long): Instant? =
        jdbc.queryForObject("SELECT records_deleted_at FROM trip WHERE id = ?", Timestamp::class.java, tripId)?.toInstant()

    companion object {
        private val NOW: Instant = Instant.parse("2026-12-10T03:50:00+09:00")
        private const val DAY = 24 * 60 * 60L

        @JvmStatic
        fun fixedClock(): Clock = Clock.fixed(NOW, ZoneOffset.UTC)
    }
}
