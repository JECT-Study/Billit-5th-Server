package com.ject.module.settlement.implement

import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 만료된 정산 준비(`DRAFT`)가 점유한 지출을 풀고 그 준비를 논리 삭제합니다. 별도 스케줄러 없이 지출을 얻으려는 요청이 있을 때만 부릅니다. */
@Component
class ExpiredSettlementPreparationCleaner(
    private val settlementRepository: SettlementRepository,
    private val expenseRepository: ExpenseRepository,
    private val clock: Clock,
) {
    /**
     * [settlementId]의 정산 행을 잠근 뒤의 서버 시각으로, 삭제되지 않은 [tripId]의 `DRAFT`이고 만료 시각이 그 시각 이하이면 지출 점유를 풀고 논리 삭제한 뒤 `true`입니다.
     * 없거나 발행됐거나 다른 요청이 연장했거나 이미 삭제됐으면 아무것도 바꾸지 않고 `false`입니다.
     *
     * 트랜잭션: 호출하는 쪽의 트랜잭션에 참여하며, 없으면 새로 엽니다. 정산 행을 먼저 잠근 뒤 지출을 ID 오름차순으로 잠급니다.
     */
    @Transactional
    fun cleanUp(
        tripId: Long,
        settlementId: Long,
    ): Boolean {
        val settlement = settlementRepository.findSettlementForUpdate(settlementId) ?: return false
        val now = clock.instant()
        val expiresAt = settlement.preparationLockExpiresAt
        if (settlement.tripId != tripId ||
            settlement.isDeleted() ||
            settlement.status != SettlementStatus.DRAFT ||
            expiresAt == null ||
            expiresAt.isAfter(now)
        ) {
            return false
        }

        expenseRepository.releaseSettlementOccupation(settlementId, tripId)
        settlementRepository.deletePreparation(settlementId, now)
        return true
    }
}
