package com.ject.module.settlement.infra.persistence.jpa

import com.ject.module.settlement.domain.SettlementExpense
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface SettlementExpenseJpaRepository : JpaRepository<SettlementExpense, Long> {
    /**
     * 지출마다 INSERT를 실행하지 않도록 [expenseIds]를 배열 하나로 넘겨 한 번에 넣습니다.
     *
     * 직접 실행한 SQL은 Auditing을 거치지 않으므로 생성 시각과 수정 시각도 이 쿼리에서 기록합니다.
     * 지출 ID 오름차순으로 넣어, 외래 키 확인이 지출 행을 잠그는 순서를 정산 준비의 지출 점유와 맞춥니다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        """
        INSERT INTO settlement_expense (settlement_id, trip_id, expense_id, created_at, updated_at)
        SELECT :settlementId, :tripId, target.expense_id, :now, :now
        FROM unnest(:expenseIds) AS target(expense_id)
        ORDER BY target.expense_id
        """,
        nativeQuery = true,
    )
    fun insertAll(
        @Param("settlementId") settlementId: Long,
        @Param("tripId") tripId: Long,
        @Param("expenseIds") expenseIds: Array<Long>,
        @Param("now") now: Instant,
    ): Int
}
