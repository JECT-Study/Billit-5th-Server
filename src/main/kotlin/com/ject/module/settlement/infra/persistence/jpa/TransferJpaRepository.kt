package com.ject.module.settlement.infra.persistence.jpa

import com.ject.module.settlement.domain.Transfer
import org.springframework.data.jpa.repository.JpaRepository

interface TransferJpaRepository : JpaRepository<Transfer, Long> {
    fun findBySettlementIdOrderById(settlementId: Long): List<Transfer>
}
