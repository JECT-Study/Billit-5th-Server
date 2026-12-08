package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementPreparationViewResult
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** 정산 준비를 시작한 관리자가 그 준비의 대상 지출, 마지막 미리보기에서 고른 정산 방식과 만료 시각을 조회합니다. 조회만 하며 잠금 토큰을 새로 발급하지 않습니다. */
@Service
class GetSettlementPreparationUseCase(
    private val tripRepository: TripRepository,
    private val settlementRepository: SettlementRepository,
    private val expenseRepository: ExpenseRepository,
    private val clock: Clock,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)인 관리자가 아니면 403입니다.
     * 2. 정산이 없거나 이 여행의 정산이 아니면 404입니다.
     * 3. 논리 삭제됐거나 `DRAFT`가 아니거나, 요청한 관리자가 시작한 준비가 아니거나, [lockToken]이 다르거나, 만료 시각이 현재 시각 이하이면
     *    409 `SETTLEMENT_PREPARATION_INVALID`입니다.
     */
    @Transactional(readOnly = true)
    fun get(
        memberId: Long,
        tripId: Long,
        settlementId: Long,
        lockToken: UUID,
    ): SettlementPreparationViewResult {
        tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val admin =
            tripRepository.findParticipants(tripId).firstOrNull {
                it.memberId == memberId && it.status == TripMemberStatus.MEMBER && it.role == TripMemberRole.ADMIN
            } ?: throw BusinessException(CommonErrorCode.FORBIDDEN)
        val settlement = settlementRepository.findSettlement(settlementId)
        if (settlement == null || settlement.tripId != tripId) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        val expiresAt = settlement.preparationLockExpiresAt
        if (settlement.isDeleted() ||
            settlement.status != SettlementStatus.DRAFT ||
            settlement.preparationLockOwnerTripMemberId != admin.tripMemberId ||
            settlement.preparationLockToken != lockToken ||
            expiresAt == null ||
            !expiresAt.isAfter(clock.instant())
        ) {
            throw BusinessException(SettlementErrorCode.PREPARATION_INVALID)
        }

        return SettlementPreparationViewResult(
            settlementId = settlementId,
            expenseIds = expenseRepository.findExpenseIdsBySettlementId(settlementId),
            settlementMethod = settlement.settlementMethod,
            expiresAt = expiresAt,
        )
    }
}
