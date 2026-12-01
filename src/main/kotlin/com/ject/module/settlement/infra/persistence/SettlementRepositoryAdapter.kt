package com.ject.module.settlement.infra.persistence

import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.infra.persistence.jpa.SettlementJpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class SettlementRepositoryAdapter(
    private val settlementJpaRepository: SettlementJpaRepository,
) : SettlementRepository {
    override fun saveSettlement(settlement: Settlement): Long = checkNotNull(settlementJpaRepository.save(settlement).id)

    override fun findSettlement(settlementId: Long): Settlement? = settlementJpaRepository.findByIdOrNull(settlementId)
}
