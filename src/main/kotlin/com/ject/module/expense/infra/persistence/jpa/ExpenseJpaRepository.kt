package com.ject.module.expense.infra.persistence.jpa

import com.ject.module.expense.domain.Expense
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.ExpenseSettlementCounts
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.expense.domain.RateSource
import com.ject.module.expense.domain.SplitType
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

interface ExpenseJpaRepository : JpaRepository<Expense, Long> {
    @Query(
        """
        SELECT COUNT(*) FILTER (WHERE s.id IS NULL OR s.status IN ('DRAFT', 'CANCELED')) AS unsettled_expense_count,
               COUNT(DISTINCT s.id) FILTER (WHERE s.status = 'IN_PROGRESS') AS in_progress_settlement_count
        FROM expense e
        LEFT JOIN settlement s ON s.id = e.settlement_id AND s.trip_id = e.trip_id AND s.deleted_at IS NULL
        WHERE e.trip_id = :tripId AND e.deleted_at IS NULL
          AND (e.payer_trip_member_id = :tripMemberId OR EXISTS (
              SELECT 1 FROM expense_share_amount a WHERE a.expense_id = e.id AND a.trip_member_id = :tripMemberId
          ))
        """,
        nativeQuery = true,
    )
    fun findMemberSettlementCounts(
        @Param("tripId") tripId: Long,
        @Param("tripMemberId") tripMemberId: Long,
    ): ExpenseSettlementCounts

    fun findByIdempotencyKey(idempotencyKey: UUID): Expense?

    fun existsByTripIdAndDeletedAtIsNull(tripId: Long): Boolean

    @Query("SELECT e.id FROM Expense e WHERE e.settlementId = :settlementId ORDER BY e.id")
    fun findIdsBySettlementId(
        @Param("settlementId") settlementId: Long,
    ): List<Long>

    fun findBySettlementIdOrderById(settlementId: Long): List<Expense>

    @Modifying(clearAutomatically = true)
    @Query(
        """
        UPDATE Expense e
        SET e.editLockOwnerTripMemberId = :ownerTripMemberId,
            e.editLockToken = :token,
            e.editLockExpiresAt = :expiresAt
        WHERE e.id = :expenseId AND e.tripId = :tripId AND e.deletedAt IS NULL AND e.settlementId IS NULL
          AND (e.editLockExpiresAt IS NULL OR e.editLockExpiresAt <= :now)
        """,
    )
    fun acquireEditLock(
        @Param("expenseId") expenseId: Long,
        @Param("tripId") tripId: Long,
        @Param("ownerTripMemberId") ownerTripMemberId: Long,
        @Param("token") token: UUID,
        @Param("expiresAt") expiresAt: Instant,
        @Param("now") now: Instant,
    ): Int

    @Modifying(clearAutomatically = true)
    @Query(
        """
        UPDATE expense
        SET edit_lock_expires_at = edit_lock_expires_at + (:extensionSeconds * interval '1 second')
        WHERE id = :expenseId AND trip_id = :tripId AND deleted_at IS NULL AND settlement_id IS NULL
          AND edit_lock_owner_trip_member_id = :ownerTripMemberId AND edit_lock_token = :token AND edit_lock_expires_at > :now
        """,
        nativeQuery = true,
    )
    fun extendEditLock(
        @Param("expenseId") expenseId: Long,
        @Param("tripId") tripId: Long,
        @Param("ownerTripMemberId") ownerTripMemberId: Long,
        @Param("token") token: UUID,
        @Param("extensionSeconds") extensionSeconds: Long,
        @Param("now") now: Instant,
    ): Int

    @Modifying(clearAutomatically = true)
    @Query(
        """
        UPDATE Expense e
        SET e.editLockOwnerTripMemberId = NULL, e.editLockToken = NULL, e.editLockExpiresAt = NULL
        WHERE e.id = :expenseId AND e.tripId = :tripId
          AND e.editLockOwnerTripMemberId = :ownerTripMemberId AND e.editLockToken = :token
        """,
    )
    fun releaseEditLock(
        @Param("expenseId") expenseId: Long,
        @Param("tripId") tripId: Long,
        @Param("ownerTripMemberId") ownerTripMemberId: Long,
        @Param("token") token: UUID,
    ): Int

    /** 벌크 UPDATE는 Auditing을 거치지 않으므로 수정 시각도 이 쿼리에서 바꿉니다. */
    @Modifying(clearAutomatically = true)
    @Query(
        """
        UPDATE Expense e
        SET e.name = :name,
            e.splitType = :splitType,
            e.originalAmount = :originalAmount,
            e.discountAmount = :discountAmount,
            e.amount = :amount,
            e.currency = :currency,
            e.paidDate = :paidDate,
            e.payerTripMemberId = :payerTripMemberId,
            e.paymentMethod = :paymentMethod,
            e.exchangeRate = :exchangeRate,
            e.exchangeRateSource = :exchangeRateSource,
            e.exchangeRateProvider = :exchangeRateProvider,
            e.exchangeRateBaseDate = :exchangeRateBaseDate,
            e.krwAmount = :krwAmount,
            e.updatedAt = :now
        WHERE e.id = :expenseId AND e.tripId = :tripId AND e.deletedAt IS NULL AND e.settlementId IS NULL
          AND e.editLockOwnerTripMemberId = :ownerTripMemberId AND e.editLockToken = :token AND e.editLockExpiresAt > :now
        """,
    )
    fun updateIfEditLocked(
        @Param("expenseId") expenseId: Long,
        @Param("tripId") tripId: Long,
        @Param("ownerTripMemberId") ownerTripMemberId: Long,
        @Param("token") token: UUID,
        @Param("name") name: String,
        @Param("splitType") splitType: SplitType,
        @Param("originalAmount") originalAmount: Long,
        @Param("discountAmount") discountAmount: Long,
        @Param("amount") amount: Long,
        @Param("currency") currency: ExpenseCurrency,
        @Param("paidDate") paidDate: LocalDate,
        @Param("payerTripMemberId") payerTripMemberId: Long,
        @Param("paymentMethod") paymentMethod: PaymentMethod,
        @Param("exchangeRate") exchangeRate: BigDecimal,
        @Param("exchangeRateSource") exchangeRateSource: RateSource,
        @Param("exchangeRateProvider") exchangeRateProvider: String?,
        @Param("exchangeRateBaseDate") exchangeRateBaseDate: LocalDate?,
        @Param("krwAmount") krwAmount: Long,
        @Param("now") now: Instant,
    ): Int

    /** 행을 지우지 않고 삭제 시각을 기록합니다. 벌크 UPDATE는 Auditing을 거치지 않으므로 수정 시각도 이 쿼리에서 바꿉니다. */
    @Modifying(clearAutomatically = true)
    @Query(
        """
        UPDATE Expense e
        SET e.deletedAt = :now, e.updatedAt = :now
        WHERE e.id = :expenseId AND e.tripId = :tripId AND e.deletedAt IS NULL AND e.settlementId IS NULL
          AND (e.editLockExpiresAt IS NULL OR e.editLockExpiresAt <= :now)
        """,
    )
    fun deleteIfUnlocked(
        @Param("expenseId") expenseId: Long,
        @Param("tripId") tripId: Long,
        @Param("now") now: Instant,
    ): Int

    /**
     * UPDATE는 정렬 순서를 지정할 수 없으므로 하위 쿼리의 `ORDER BY id FOR UPDATE`로 지출 ID 오름차순으로 행 잠금을 먼저 얻습니다.
     * 기다린 뒤에는 PostgreSQL이 갱신된 행으로 바깥 조건을 다시 판단합니다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        """
        UPDATE expense
        SET settlement_id = :settlementId,
            edit_lock_owner_trip_member_id = NULL,
            edit_lock_token = NULL,
            edit_lock_expires_at = NULL
        WHERE id IN (SELECT id FROM expense WHERE id IN (:expenseIds) ORDER BY id FOR UPDATE)
          AND trip_id = :tripId AND deleted_at IS NULL AND settlement_id IS NULL
          AND (edit_lock_expires_at IS NULL OR edit_lock_expires_at <= :now)
        """,
        nativeQuery = true,
    )
    fun occupyForSettlement(
        @Param("expenseIds") expenseIds: Collection<Long>,
        @Param("tripId") tripId: Long,
        @Param("settlementId") settlementId: Long,
        @Param("now") now: Instant,
    ): Int

    /** [occupyForSettlement]가 점유하지 못한 지출 중 수정 중인 지출만 가려냅니다. */
    @Query(
        """
        SELECT e.id FROM Expense e
        WHERE e.id IN :expenseIds AND e.tripId = :tripId AND e.deletedAt IS NULL AND e.settlementId IS NULL
          AND e.editLockExpiresAt > :now
        ORDER BY e.id
        """,
    )
    fun findEditLockedIds(
        @Param("expenseIds") expenseIds: Collection<Long>,
        @Param("tripId") tripId: Long,
        @Param("now") now: Instant,
    ): List<Long>

    /** [occupyForSettlement]와 같이 하위 쿼리의 `ORDER BY id FOR UPDATE`로 지출 ID 오름차순으로 행 잠금을 먼저 얻습니다. */
    @Modifying(clearAutomatically = true)
    @Query(
        """
        UPDATE expense
        SET settlement_id = NULL
        WHERE id IN (SELECT id FROM expense WHERE settlement_id = :settlementId AND trip_id = :tripId ORDER BY id FOR UPDATE)
          AND settlement_id = :settlementId AND trip_id = :tripId
        """,
        nativeQuery = true,
    )
    fun releaseSettlementOccupation(
        @Param("settlementId") settlementId: Long,
        @Param("tripId") tripId: Long,
    ): Int

    /** 정산 준비(`DRAFT`)가 점유한 지출은 준비가 계산에 쓰므로 빼고, 준비가 끝난 뒤 다음 실행에서 지웁니다. */
    @Query(
        """
        SELECT e FROM Expense e, TripMember tm, Member m
        WHERE tm.id = e.payerTripMemberId AND tm.status = :withdrawnStatus AND m.id = tm.memberId AND m.withdrawnAt <= :cutoff
          AND NOT EXISTS (SELECT s.id FROM Settlement s WHERE s.id = e.settlementId AND s.status = :draftStatus)
        ORDER BY e.id
        """,
    )
    fun findExpiredWithdrawnPayerExpenses(
        @Param("withdrawnStatus") withdrawnStatus: TripMemberStatus,
        @Param("draftStatus") draftStatus: SettlementStatus,
        @Param("cutoff") cutoff: Instant,
    ): List<Expense>

    @Query(
        """
        SELECT e.id FROM Expense e, TripMember tm, Settlement s
        WHERE tm.id = e.payerTripMemberId AND tm.status = :withdrawnStatus
          AND s.id = e.settlementId AND s.status = :completedStatus
          AND EXISTS (SELECT i.id FROM ExpenseItem i WHERE i.expenseId = e.id)
        ORDER BY e.id
        """,
    )
    fun findSettledWithdrawnPayerExpenseIdsWithItems(
        @Param("withdrawnStatus") withdrawnStatus: TripMemberStatus,
        @Param("completedStatus") completedStatus: SettlementStatus,
    ): List<Long>

    @Query(
        """
        SELECT e.id FROM Expense e, TripMember tm, Member m
        WHERE tm.tripId = e.tripId AND tm.role = :adminRole AND tm.status = :withdrawnStatus
          AND m.id = tm.memberId AND m.withdrawnAt <= :cutoff
          AND NOT EXISTS (SELECT se.id FROM SettlementExpense se WHERE se.expenseId = e.id)
        ORDER BY e.id
        """,
    )
    fun findExpiredWithdrawnAdminTripExpenseIds(
        @Param("adminRole") adminRole: TripMemberRole,
        @Param("withdrawnStatus") withdrawnStatus: TripMemberStatus,
        @Param("cutoff") cutoff: Instant,
    ): List<Long>

    @Modifying(clearAutomatically = true)
    @Query("DELETE FROM Expense e WHERE e.id = :id")
    fun deletePermanently(
        @Param("id") id: Long,
    ): Int
}
