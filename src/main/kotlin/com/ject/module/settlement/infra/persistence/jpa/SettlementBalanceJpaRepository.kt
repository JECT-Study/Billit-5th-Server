package com.ject.module.settlement.infra.persistence.jpa

import com.ject.module.settlement.domain.SettlementBalance
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface SettlementBalanceJpaRepository : JpaRepository<SettlementBalance, Long> {
    fun findBySettlementIdIn(settlementIds: Collection<Long>): List<SettlementBalance>

    @Modifying(clearAutomatically = true)
    @Query("DELETE FROM SettlementBalance b WHERE b.settlementId IN :settlementIds AND b.tripMemberId IN :tripMemberIds")
    fun deleteByParticipants(
        @Param("settlementIds") settlementIds: Collection<Long>,
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
    ): Int
}
