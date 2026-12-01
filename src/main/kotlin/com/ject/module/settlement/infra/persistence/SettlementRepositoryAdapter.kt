package com.ject.module.settlement.infra.persistence

import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.infra.persistence.jpa.SettlementJpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class SettlementRepositoryAdapter(
    private val settlementJpaRepository: SettlementJpaRepository,
) : SettlementRepository {
    override fun saveSettlement(settlement: Settlement): Long = checkNotNull(settlementJpaRepository.save(settlement).id)

    override fun findSettlement(settlementId: Long): Settlement? = settlementJpaRepository.findByIdOrNull(settlementId)

    override fun findSettlementForUpdate(settlementId: Long): Settlement? = settlementJpaRepository.findByIdForUpdate(settlementId)

    override fun extendPreparationLock(
        settlementId: Long,
        expiresAt: Instant,
    ) {
        settlementJpaRepository.updatePreparationLockExpiresAt(settlementId, expiresAt)
    }

    override fun deletePreparation(
        settlementId: Long,
        now: Instant,
    ) {
        settlementJpaRepository.deletePreparation(settlementId, now)
    }
}
