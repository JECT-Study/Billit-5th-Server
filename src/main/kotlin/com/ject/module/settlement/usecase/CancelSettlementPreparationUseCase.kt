package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** 정산 준비를 시작한 관리자가 발행 전에 준비를 그만두며 대상 지출의 점유를 풉니다. */
@Service
class CancelSettlementPreparationUseCase(
    private val tripRepository: TripRepository,
    private val settlementRepository: SettlementRepository,
    private val expenseRepository: ExpenseRepository,
    private val clock: Clock,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)인 관리자가 아니면 403입니다.
     * 2. 정산 행을 잠그며, 정산이 없거나 이 여행의 정산이 아니면 404입니다.
     * 3. `DRAFT`가 아니거나(발행됨), 요청한 관리자가 시작한 준비가 아니거나, [lockToken]이 다르면 409 `SETTLEMENT_PREPARATION_INVALID`이며 점유를 그대로 둡니다.
     * 4. 이미 논리 삭제된 준비면 같은 요청을 다시 보낸 것으로 보고 아무것도 바꾸지 않고 끝냅니다.
     * 5. 만료 여부와 관계없이 이 정산이 점유한 지출을 모두 풀고 정산을 논리 삭제합니다. 둘은 한 트랜잭션에서 함께 반영됩니다.
     */
    @Transactional
    fun cancel(
        memberId: Long,
        tripId: Long,
        settlementId: Long,
        lockToken: UUID,
    ) {
        tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val admin =
            tripRepository.findParticipants(tripId).firstOrNull {
                it.memberId == memberId && it.status == TripMemberStatus.MEMBER && it.role == TripMemberRole.ADMIN
            } ?: throw BusinessException(CommonErrorCode.FORBIDDEN)
        val settlement = settlementRepository.findSettlementForUpdate(settlementId)
        if (settlement == null || settlement.tripId != tripId) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        if (settlement.status != SettlementStatus.DRAFT ||
            settlement.preparationLockOwnerTripMemberId != admin.tripMemberId ||
            settlement.preparationLockToken != lockToken
        ) {
            throw BusinessException(SettlementErrorCode.PREPARATION_INVALID)
        }
        if (settlement.isDeleted()) {
            return
        }

        expenseRepository.releaseSettlementOccupation(settlementId, tripId)
        settlementRepository.deletePreparation(settlementId, clock.instant())
    }
}
