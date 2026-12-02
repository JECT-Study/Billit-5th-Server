package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementPreparationResult
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.StartSettlementPreparationCommand
import com.ject.module.settlement.implement.ExpiredSettlementPreparationCleaner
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
    private val expiredSettlementPreparationCleaner: ExpiredSettlementPreparationCleaner,
    private val clock: Clock,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)인 관리자가 아니거나 확정 전 여행이면 403입니다.
     * 2. 이 여행의 만료된 준비 정산을 정산 ID 오름차순으로 [ExpiredSettlementPreparationCleaner]로 정리해, 그 준비가 점유했던 지출을 다시 고를 수 있게 합니다.
     *    정리는 이 트랜잭션에 참여하므로 시작이 실패하면 함께 롤백됩니다.
     *    정리에서 잡는 지출 행 잠금은 5번의 ID 오름차순 잠금과 순서가 다를 수 있습니다. 같은 여행 관리자가 준비 만료 시각 직전과 직후에 시작을 동시에 보내면
     *    교착이 생길 수 있고, PostgreSQL이 한쪽을 중단해 500이 됩니다. 관리자 한 명의 동시 요청이 만료 시각에 걸칠 때만 생겨 재시도 없이 둡니다.
     * 3. 개별 선택은 중복을 없앤 ID를 대상으로 합니다. 전체 선택은 결제 날짜 시작일이 종료일보다 뒤면 400이고, 페이지와 관계없이 필터에 맞는 이 여행의
     *    삭제되지 않았고 정산이 점유하지 않았으며 유효한 수정 잠금이 없는 지출에서 제외 ID를 뺀 지출을 대상으로 합니다.
     *    지출 목록에서 선택할 수 없는 지출(수정 중)을 앱이 제외 ID로 보내지 않아도 되게 하려는 것이고, 대상을 구한 뒤 잠금이 걸리면 5번에서 409가 됩니다.
     *    대상이 없거나 [SettlementPreparationResult.MAX_EXPENSE_COUNT]개를 넘으면 400입니다.
     * 4. 발행 시각과 정산 방식이 없는 `DRAFT`를 새 토큰, 요청한 관리자와 현재 시각+[SettlementPreparationResult.DURATION](초 단위로 내림)의 만료 시각으로 저장합니다.
     * 5. 고른 지출을 조건부 UPDATE 한 번으로 점유하고, 점유한 수가 고른 수보다 적으면 409 `SETTLEMENT_EXPENSE_UNAVAILABLE`로 `DRAFT` 저장과 점유를 모두 롤백합니다. 없거나 삭제됐거나 다른 여행의 지출도 점유하지 못한 것으로 봅니다.
     */
    @Transactional
    fun start(
        memberId: Long,
        tripId: Long,
        command: StartSettlementPreparationCommand,
    ): SettlementPreparationResult {
        val tripStatus = tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val admin =
            tripRepository.findParticipants(tripId).firstOrNull {
                it.memberId == memberId && it.status == TripMemberStatus.MEMBER && it.role == TripMemberRole.ADMIN
            } ?: throw BusinessException(CommonErrorCode.FORBIDDEN)
        if (tripStatus != TripStatus.CONFIRMED) {
            throw BusinessException(CommonErrorCode.FORBIDDEN)
        }
        val now = clock.instant()
        settlementRepository
            .findExpiredPreparationIds(tripId, now)
            .forEach { expiredSettlementPreparationCleaner.cleanUp(tripId, it) }
        val targetIds =
            when (command) {
                is StartSettlementPreparationCommand.Explicit -> {
                    command.expenseIds.distinct()
                }

                is StartSettlementPreparationCommand.Filter -> {
                    if (command.fromDate != null && command.toDate != null && command.fromDate.isAfter(command.toDate)) {
                        throw BusinessException(CommonErrorCode.INVALID_REQUEST)
                    }
                    val excludedIds = command.excludedExpenseIds.toSet()
                    expenseRepository.findUnsettledExpenseIds(tripId, command.fromDate, command.toDate, now).filterNot { it in excludedIds }
                }
            }.sorted()
        if (targetIds.isEmpty() || targetIds.size > SettlementPreparationResult.MAX_EXPENSE_COUNT) {
            throw BusinessException(CommonErrorCode.INVALID_REQUEST)
        }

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
