package com.ject.module.expense.infra.persistence.jpa

import com.ject.module.expense.domain.ExpenseShareAmount
import com.ject.module.expense.domain.ExpenseShareTotalResult
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface ExpenseShareAmountJpaRepository : JpaRepository<ExpenseShareAmount, Long> {
    fun findByExpenseIdOrderByTripMemberId(expenseId: Long): List<ExpenseShareAmount>

    /** 지출을 삭제해도 부담액 행은 남으므로 지출을 조인해 삭제되지 않은 지출의 부담액만 더합니다. */
    @Query(
        """
        SELECT new com.ject.module.expense.domain.ExpenseShareTotalResult(s.tripMemberId, SUM(s.krwAmount))
        FROM ExpenseShareAmount s
        JOIN Expense e ON e.id = s.expenseId
        WHERE s.tripMemberId IN :tripMemberIds
          AND e.deletedAt IS NULL
        GROUP BY s.tripMemberId
        """,
    )
    fun findShareTotals(
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
    ): List<ExpenseShareTotalResult>

    /** 지출마다 조회하지 않도록 지출을 조인해 [settlementId]의 정산이 점유한 지출의 부담액을 한 번에 읽습니다. */
    @Query(
        """
        SELECT s
        FROM ExpenseShareAmount s
        JOIN Expense e ON e.id = s.expenseId
        WHERE e.settlementId = :settlementId
        ORDER BY s.expenseId, s.tripMemberId
        """,
    )
    fun findBySettlementId(
        @Param("settlementId") settlementId: Long,
    ): List<ExpenseShareAmount>

    /** 지출마다 조회하지 않도록 포함 지출 연결을 조인해 [settlementId]의 정산에 포함한 지출의 부담액을 한 번에 읽습니다. */
    @Query(
        """
        SELECT s
        FROM ExpenseShareAmount s
        JOIN SettlementExpense se ON se.expenseId = s.expenseId
        WHERE se.settlementId = :settlementId
        ORDER BY s.expenseId, s.tripMemberId
        """,
    )
    fun findIncludedInSettlement(
        @Param("settlementId") settlementId: Long,
    ): List<ExpenseShareAmount>

    @Modifying(clearAutomatically = true)
    @Query("DELETE FROM ExpenseShareAmount s WHERE s.expenseId = :expenseId")
    fun deleteAllByExpenseId(
        @Param("expenseId") expenseId: Long,
    ): Int
}
