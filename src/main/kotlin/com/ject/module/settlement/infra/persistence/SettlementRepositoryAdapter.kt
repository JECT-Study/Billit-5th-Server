package com.ject.module.settlement.infra.persistence

import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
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

    override fun findExpiredPreparationIds(
        tripId: Long,
        now: Instant,
    ): List<Long> = settlementJpaRepository.findExpiredPreparationIds(tripId, SettlementStatus.DRAFT, now)

    override fun extendPreparationLock(
        settlementId: Long,
        expiresAt: Instant,
    ) {
        settlementJpaRepository.updatePreparationLockExpiresAt(settlementId, expiresAt)
    }

    override fun changeSettlementMethod(
        settlementId: Long,
        settlementMethod: SettlementMethod,
        settlementCurrency: String?,
        now: Instant,
    ) {
        // 호출하는 쪽이 행을 잠그고 확인했으므로 0건이면 확인과 쓰기가 어긋난 것입니다. 예외로 트랜잭션을 롤백합니다.
        val updated =
            settlementJpaRepository.updateSettlementMethod(settlementId, settlementMethod, settlementCurrency, now, SettlementStatus.DRAFT)
        check(updated == 1) { "정산 방식을 바꿀 준비 정산이 없습니다: $settlementId" }
    }

    override fun deletePreparation(
        settlementId: Long,
        now: Instant,
    ) {
        // 호출하는 쪽이 행을 잠그고 확인했으므로 0건이면 확인과 쓰기가 어긋난 것입니다. 예외로 지출 점유 해제까지 롤백합니다.
        check(
            settlementJpaRepository.deletePreparation(settlementId, now, SettlementStatus.DRAFT) == 1,
        ) { "삭제할 준비 정산이 없습니다: $settlementId" }
    }

    override fun existsPublishedSettlement(tripId: Long): Boolean =
        settlementJpaRepository.existsByTripIdAndStatusNot(tripId, SettlementStatus.DRAFT)
}
