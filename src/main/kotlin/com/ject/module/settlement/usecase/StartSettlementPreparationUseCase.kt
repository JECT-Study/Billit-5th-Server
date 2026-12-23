package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.global.error.FieldError
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.expense.domain.ExpenseUnavailableReason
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
     * 3. 대상은 요청한 지출 ID에서 중복을 없앤 집합입니다. 대상이 없거나 [SettlementPreparationResult.MAX_EXPENSE_COUNT]개를 넘으면 400입니다.
     * 4. 발행 시각과 정산 방식이 없는 `DRAFT`를 새 토큰, 요청한 관리자와 현재 시각+[SettlementPreparationResult.DURATION](초 단위로 내림)의 만료 시각으로 저장합니다.
     * 5. 고른 지출을 조건부 UPDATE 한 번으로 점유하고, 점유한 수가 고른 수보다 적으면 409 `SETTLEMENT_EXPENSE_UNAVAILABLE`로 `DRAFT` 저장과 점유를 모두 롤백합니다. 없거나 삭제됐거나 다른 여행의 지출도 점유하지 못한 것으로 봅니다.
     *    점유하지 못한 지출마다 요청 내 위치를 `expenseIds[인덱스]`로, 이유(수정 중, 다른 정산에 포함, 없거나 삭제됨)를 응답의 `errors`에 담습니다. 같은 ID가 여러 번 들어왔으면 위치마다 담습니다.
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
        val targetIds = command.expenseIds.distinct().sorted()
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
            val unavailableReasons = expenseRepository.findUnavailableReasons(targetIds, tripId, settlementId, now)
            val errors =
                command.expenseIds
                    .mapIndexedNotNull { index, expenseId ->
                        unavailableReasons[expenseId]?.let { FieldError(field = "expenseIds[$index]", reason = it.message()) }
                    }.takeIf { it.isNotEmpty() }
            throw BusinessException(SettlementErrorCode.EXPENSE_UNAVAILABLE, errors = errors)
        }

        return SettlementPreparationResult(settlementId, targetIds, lockToken, expiresAt)
    }

    private fun ExpenseUnavailableReason.message(): String =
        when (this) {
            ExpenseUnavailableReason.EDIT_LOCKED -> "수정 중인 지출입니다."
            ExpenseUnavailableReason.IN_OTHER_SETTLEMENT -> "다른 정산에 포함된 지출입니다."
            ExpenseUnavailableReason.NOT_FOUND -> "없거나 삭제된 지출입니다."
        }
}
