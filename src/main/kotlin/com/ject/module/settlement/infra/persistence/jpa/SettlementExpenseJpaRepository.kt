package com.ject.module.settlement.infra.persistence.jpa

import com.ject.module.settlement.domain.IncludedExpenseTotalResult
import com.ject.module.settlement.domain.SettlementExpense
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface SettlementExpenseJpaRepository : JpaRepository<SettlementExpense, Long> {
    fun findBySettlementIdOrderByPaidDateAscExpenseIdAsc(settlementId: Long): List<SettlementExpense>

    @Query(
        """
        SELECT new com.ject.module.settlement.domain.IncludedExpenseTotalResult(
            se.settlementId, se.currency, COUNT(se), SUM(se.amount), SUM(se.krwAmount)
        )
        FROM SettlementExpense se
        WHERE se.settlementId IN :settlementIds
        GROUP BY se.settlementId, se.currency
        """,
    )
    fun findTotals(
        @Param("settlementIds") settlementIds: Collection<Long>,
    ): List<IncludedExpenseTotalResult>

    /**
     * 정산이 점유한 지출 중 [expenseIds]의 값을 포함 지출 스냅샷으로 복사합니다. 지출마다 INSERT를 실행하지 않도록 배열 하나로 넘겨 한 번에 넣습니다.
     *
     * 직접 실행한 SQL은 Auditing을 거치지 않으므로 생성 시각과 수정 시각도 이 쿼리에서 기록합니다.
     * 지출 ID 오름차순으로 넣어, 외래 키 확인이 지출 행을 잠그는 순서를 정산 준비의 지출 점유와 맞춥니다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        """
        INSERT INTO settlement_expense (
            settlement_id, trip_id, expense_id,
            name, paid_date, payment_method, payer_trip_member_id,
            currency, amount, exchange_rate, krw_amount,
            created_at, updated_at
        )
        SELECT :settlementId, e.trip_id, e.id,
               e.name, e.paid_date, e.payment_method, e.payer_trip_member_id,
               e.currency, e.amount, e.exchange_rate, e.krw_amount,
               :now, :now
        FROM expense e
        WHERE e.id = ANY(:expenseIds)
          AND e.settlement_id = :settlementId
          AND e.trip_id = :tripId
          AND e.deleted_at IS NULL
        ORDER BY e.id
        """,
        nativeQuery = true,
    )
    fun insertAll(
        @Param("settlementId") settlementId: Long,
        @Param("tripId") tripId: Long,
        @Param("expenseIds") expenseIds: Array<Long>,
        @Param("now") now: Instant,
    ): Int

    /** [settlementId]의 포함 지출 스냅샷마다 지출의 부담액을 복사합니다. 포함 지출 스냅샷을 저장한 뒤에 실행합니다. */
    @Modifying(clearAutomatically = true)
    @Query(
        """
        INSERT INTO settlement_expense_share (settlement_expense_id, trip_member_id, amount, krw_amount)
        SELECT se.id, sa.trip_member_id, sa.amount, sa.krw_amount
        FROM settlement_expense se
        JOIN expense_share_amount sa ON sa.expense_id = se.expense_id
        WHERE se.settlement_id = :settlementId
        """,
        nativeQuery = true,
    )
    fun insertShares(
        @Param("settlementId") settlementId: Long,
    ): Int

    /** 부담액을 먼저 지운 뒤에 부릅니다. */
    @Modifying(clearAutomatically = true)
    @Query("DELETE FROM SettlementExpense se WHERE se.settlementId IN :settlementIds AND se.payerTripMemberId IN :tripMemberIds")
    fun deleteByPayers(
        @Param("settlementIds") settlementIds: Collection<Long>,
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
    ): Int
}
