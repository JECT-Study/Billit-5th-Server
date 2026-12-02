package com.ject.module.settlement.infra.persistence.jpa

import com.ject.module.settlement.domain.Settlement
import org.springframework.data.jpa.repository.JpaRepository

interface SettlementJpaRepository : JpaRepository<Settlement, Long>
