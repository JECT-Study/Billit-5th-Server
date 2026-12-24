package com.ject.module.trip.usecase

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

class DeleteWithdrawnAdminTripRecordsUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var deleteWithdrawnAdminTripRecordsUseCase: DeleteWithdrawnAdminTripRecordsUseCase

    @TestBean(methodName = "fixedClock")
    private lateinit var clock: Clock

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update(
                    "DELETE FROM settlement_expense_share WHERE settlement_expense_id IN (SELECT id FROM settlement_expense WHERE trip_id = ?)",
                    id,
                )
                jdbc.update("DELETE FROM settlement_expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense_share_amount WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense_item_member WHERE expense_id IN (SELECT id FROM expense WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM expense_item WHERE expense_id IN (SELECT id FROM expense WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM manual_exchange_rate WHERE trip_id = ?", id)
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

        test("관리자의 탈퇴일로부터 90일이 지난 여행은 정산서가 참조하지 않는 지출과 하위 행, 지출 등록 알림, 개인 환율을 지운다") {
            // given
            val tripId = createTrip(deleted = true)
            val admin = addTripMember(tripId, createMember(withdrawnAt = NOW.minusSeconds(90 * DAY)), "ADMIN", "WITHDRAWN")
            val otherMemberId = createMember(withdrawnAt = null)
            val other = addTripMember(tripId, otherMemberId, "MEMBER", "MEMBER")

            val inProgress = createSettlement(tripId, "IN_PROGRESS", admin)
            val referenced = insertExpense(tripId, payer = other, shares = listOf(admin, other), settlementId = inProgress)
            insertSnapshot(inProgress, referenced)
            val unreferenced = insertExpense(tripId, payer = admin, shares = listOf(admin, other))
            jdbc.update(
                "INSERT INTO notification (member_id, type, trip_id, actor_trip_member_id, expense_id, created_at) " +
                    "VALUES (?, 'EXPENSE_CREATED', ?, ?, ?, now())",
                otherMemberId,
                tripId,
                admin,
                unreferenced,
            )
            val alreadyDeleted = insertExpense(tripId, payer = other, shares = listOf(other), deleted = true)
            insertManualExchangeRate(tripId, admin)
            insertManualExchangeRate(tripId, other)

            // when
            deleteWithdrawnAdminTripRecordsUseCase.delete()

            // then
            assertSoftly {
                findExpenseIds(tripId) shouldContainExactlyInAnyOrder listOf(referenced)
                countChildren(referenced) shouldBe 5
                listOf(unreferenced, alreadyDeleted).map { countChildren(it) } shouldBe listOf(0, 0)
                countManualExchangeRates(tripId) shouldBe 0
                jdbc.queryForObject("SELECT count(*) FROM notification WHERE expense_id = ?", Long::class.java, unreferenced) shouldBe 0
            }
        }

        test("관리자의 탈퇴일로부터 90일이 지나지 않았거나 관리자가 탈퇴하지 않은 여행의 기록은 그대로 둔다") {
            // given
            val recentTripId = createTrip(deleted = true)
            val recentAdmin = addTripMember(recentTripId, createMember(withdrawnAt = NOW.minusSeconds(89 * DAY)), "ADMIN", "WITHDRAWN")
            val recentExpense = insertExpense(recentTripId, payer = recentAdmin, shares = listOf(recentAdmin))
            insertManualExchangeRate(recentTripId, recentAdmin)

            val activeTripId = createTrip(deleted = false)
            val activeAdmin = addTripMember(activeTripId, createMember(withdrawnAt = null), "ADMIN", "MEMBER")
            val withdrawn = addTripMember(activeTripId, createMember(withdrawnAt = NOW.minusSeconds(90 * DAY)), "MEMBER", "WITHDRAWN")
            val activeExpense = insertExpense(activeTripId, payer = activeAdmin, shares = listOf(activeAdmin, withdrawn))
            insertManualExchangeRate(activeTripId, withdrawn)

            // when
            deleteWithdrawnAdminTripRecordsUseCase.delete()

            // then
            assertSoftly {
                findExpenseIds(recentTripId) shouldBe listOf(recentExpense)
                countChildren(recentExpense) shouldBe 3
                countManualExchangeRates(recentTripId) shouldBe 1
                findExpenseIds(activeTripId) shouldBe listOf(activeExpense)
                countChildren(activeExpense) shouldBe 5
                countManualExchangeRates(activeTripId) shouldBe 1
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

    private fun createTrip(deleted: Boolean): Long {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, deleted_at, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-08-05', '2026-08-07', 'JP', 'JPY', 4, 'CONFIRMED', ?, ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    key.toString().replace("-", "").take(20),
                    key,
                    if (deleted) Timestamp.from(NOW.minusSeconds(90 * DAY)) else null,
                ),
            )
        tripIds.add(tripId)
        return tripId
    }

    private fun addTripMember(
        tripId: Long,
        memberId: Long,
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
                if (status == "WITHDRAWN") null else "참여자$memberId".take(10),
                role,
                status,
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

    /** [payer]가 결제하고 [shares]가 100원씩 부담한 품목별 지출을 넣습니다. 하위 행은 품목 하나와 부담자마다 부담액, 품목 부담자가 하나씩입니다. */
    private fun insertExpense(
        tripId: Long,
        payer: Long,
        shares: List<Long>,
        settlementId: Long? = null,
        deleted: Boolean = false,
    ): Long {
        val amount = 100L * shares.size
        val expenseId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, " +
                        "currency, paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, " +
                        "exchange_rate_source, krw_amount, settlement_id, deleted_at, created_at, updated_at) " +
                        "VALUES (?, ?, '식사', 'ITEM', ?, 0, ?, 'KRW', '2026-08-05', ?, ?, 'CARD', 1, 'MANUAL', ?, ?, ?, now(), now()) " +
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
                    if (deleted) Timestamp.from(NOW.minusSeconds(100 * DAY)) else null,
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

    private fun insertManualExchangeRate(
        tripId: Long,
        tripMemberId: Long,
    ) {
        jdbc.update(
            "INSERT INTO manual_exchange_rate (trip_id, currency, rate, exchange_date, exchange_method, created_by_trip_member_id, " +
                "created_at, updated_at) VALUES (?, 'USD', 1400, '2026-08-05', 'CASH'::exchange_method, ?, now(), now())",
            tripId,
            tripMemberId,
        )
    }

    private fun findExpenseIds(tripId: Long): List<Long?> =
        jdbc.queryForList("SELECT id FROM expense WHERE trip_id = ? ORDER BY id", Long::class.java, tripId)

    private fun countManualExchangeRates(tripId: Long): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM manual_exchange_rate WHERE trip_id = ?", Int::class.java, tripId))

    /** 지출의 품목, 품목 부담자와 부담액 행 수를 더합니다. */
    private fun countChildren(expenseId: Long): Int =
        listOf("expense_item", "expense_item_member", "expense_share_amount").sumOf {
            checkNotNull(jdbc.queryForObject("SELECT count(*) FROM $it WHERE expense_id = ?", Int::class.java, expenseId))
        }

    companion object {
        private val NOW: Instant = Instant.parse("2026-12-10T03:50:00+09:00")
        private const val DAY = 24 * 60 * 60L

        @JvmStatic
        fun fixedClock(): Clock = Clock.fixed(NOW, ZoneOffset.UTC)
    }
}
