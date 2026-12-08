package com.ject.module.settlement.infra.persistence.jpa

import com.ject.module.settlement.domain.SettlementExpenseShare
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface SettlementExpenseShareJpaRepository : JpaRepository<SettlementExpenseShare, Long> {
    @Query(
        """
        SELECT s
        FROM SettlementExpenseShare s
        JOIN SettlementExpense se ON se.id = s.settlementExpenseId
        WHERE se.settlementId = :settlementId
        ORDER BY s.settlementExpenseId, s.tripMemberId
        """,
    )
    fun findAllBySettlementId(
        @Param("settlementId") settlementId: Long,
    ): List<SettlementExpenseShare>
}
