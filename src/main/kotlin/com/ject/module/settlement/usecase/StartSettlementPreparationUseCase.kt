package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementPreparationResult
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import com.ject.module.trip.domain.TripStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.UUID

/** 여행 관리자가 고른 지출로 정산 준비(`DRAFT`)를 시작하고 그 지출 전체를 정산에 점유시킵니다. */
@Service
class StartSettlementPreparationUseCase(
    private val tripRepository: TripRepository,
    private val settlementRepository: SettlementRepository,
    private val expenseRepository: ExpenseRepository,
    private val clock: Clock,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)인 관리자가 아니거나 확정 전 여행이면 403입니다.
     * 2. [expenseIds]의 중복을 없앤 지출이 없거나 [SettlementPreparationResult.MAX_EXPENSE_COUNT]개를 넘으면 400입니다.
     * 3. 발행 시각과 정산 방식이 없는 `DRAFT`를 새 토큰, 요청한 관리자와 현재 시각+[SettlementPreparationResult.DURATION](초 단위로 내림)의 만료 시각으로 저장합니다.
     * 4. 고른 지출을 조건부 UPDATE 한 번으로 점유하고, 점유한 수가 고른 수보다 적으면 409 `SETTLEMENT_EXPENSE_UNAVAILABLE`로 `DRAFT` 저장과 점유를 모두 롤백합니다. 없거나 삭제됐거나 다른 여행의 지출도 점유하지 못한 것으로 봅니다.
     */
    @Transactional
    fun start(
        memberId: Long,
        tripId: Long,
        expenseIds: List<Long>,
    ): SettlementPreparationResult {
        val tripStatus = tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val admin =
            tripRepository.findParticipants(tripId).firstOrNull {
                it.memberId == memberId && it.status == TripMemberStatus.MEMBER && it.role == TripMemberRole.ADMIN
            } ?: throw BusinessException(CommonErrorCode.FORBIDDEN)
        if (tripStatus != TripStatus.CONFIRMED) {
            throw BusinessException(CommonErrorCode.FORBIDDEN)
        }
        val targetIds = expenseIds.distinct().sorted()
        if (targetIds.isEmpty() || targetIds.size > SettlementPreparationResult.MAX_EXPENSE_COUNT) {
            throw BusinessException(CommonErrorCode.INVALID_REQUEST)
        }

        val now = clock.instant()
        val lockToken = UUID.randomUUID()
        val expiresAt = now.plus(SettlementPreparationResult.DURATION).truncatedTo(ChronoUnit.SECONDS)
        val settlementId =
            settlementRepository.saveSettlement(
                Settlement(
                    tripId = tripId,
                    settlementMethod = null,
                    settlementCurrency = null,
                    status = SettlementStatus.DRAFT,
                    preparationLockOwnerTripMemberId = admin.tripMemberId,
                    preparationLockToken = lockToken,
                    preparationLockExpiresAt = expiresAt,
                ),
            )
        val occupiedCount = expenseRepository.occupyForSettlement(targetIds, tripId, settlementId, now)
        if (occupiedCount != targetIds.size) {
            throw BusinessException(SettlementErrorCode.EXPENSE_UNAVAILABLE)
        }

        return SettlementPreparationResult(settlementId, targetIds, lockToken, expiresAt)
    }
}
