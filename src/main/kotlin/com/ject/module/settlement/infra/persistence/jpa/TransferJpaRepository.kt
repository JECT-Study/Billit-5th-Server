package com.ject.module.settlement.infra.persistence.jpa

import com.ject.module.settlement.domain.SettlementSendTotalResult
import com.ject.module.settlement.domain.Transfer
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface TransferJpaRepository : JpaRepository<Transfer, Long> {
    fun findBySettlementIdOrderById(settlementId: Long): List<Transfer>

    @Query(
        """
        SELECT new com.ject.module.settlement.domain.SettlementSendTotalResult(t.settlementId, t.currency, SUM(t.amount))
        FROM Transfer t
        WHERE t.settlementId IN :settlementIds AND t.senderTripMemberId IN :senderTripMemberIds
        GROUP BY t.settlementId, t.currency
        """,
    )
    fun findSendTotals(
        @Param("settlementIds") settlementIds: Collection<Long>,
        @Param("senderTripMemberIds") senderTripMemberIds: Collection<Long>,
    ): List<SettlementSendTotalResult>
}
