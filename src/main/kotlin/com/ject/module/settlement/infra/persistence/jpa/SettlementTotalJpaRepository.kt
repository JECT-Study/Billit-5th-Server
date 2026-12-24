package com.ject.module.settlement.infra.persistence.jpa

import com.ject.module.settlement.domain.SettlementTotal
import org.springframework.data.jpa.repository.JpaRepository

interface SettlementTotalJpaRepository : JpaRepository<SettlementTotal, Long> {
    fun findBySettlementIdIn(settlementIds: Collection<Long>): List<SettlementTotal>
}
