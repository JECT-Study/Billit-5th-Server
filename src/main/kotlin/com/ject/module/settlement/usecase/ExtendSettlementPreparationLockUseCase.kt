package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementPreparationResult
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** 정산 준비를 시작한 관리자가 같은 준비의 잠금 만료 시각을 늦춥니다. 지출마다 만료 시각을 두지 않고 정산 행 한 곳만 바꿉니다. */
@Service
class ExtendSettlementPreparationLockUseCase(
    private val tripRepository: TripRepository,
    private val settlementRepository: SettlementRepository,
    private val clock: Clock,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)인 관리자가 아니면 403입니다.
     * 2. 정산 행을 잠그며, 정산이 없거나 이 여행의 정산이 아니면 404입니다.
     * 3. 잠금을 얻은 뒤의 서버 시각으로, 논리 삭제됐거나 `DRAFT`가 아니거나, 요청한 관리자가 시작한 준비가 아니거나, [lockToken]이 다르거나,
     *    만료 시각이 현재 시각 이하이면 409 `SETTLEMENT_PREPARATION_INVALID`이며 되살리지 않습니다.
     * 4. 만료 시각을 기존 값과 현재 시각+[SettlementPreparationResult.DURATION](초 단위로 내림) 중 늦은 값으로 바꾸고 반환합니다.
     *    남은 시간은 [SettlementPreparationResult.DURATION]을 넘지 않으며, 정산의 수정 시각은 바꾸지 않습니다.
     */
    @Transactional
    fun extend(
        memberId: Long,
        tripId: Long,
        settlementId: Long,
        lockToken: UUID,
    ): Instant {
        tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val admin =
            tripRepository.findParticipants(tripId).firstOrNull {
                it.memberId == memberId && it.status == TripMemberStatus.MEMBER && it.role == TripMemberRole.ADMIN
            } ?: throw BusinessException(CommonErrorCode.FORBIDDEN)
        val settlement = settlementRepository.findSettlementForUpdate(settlementId)
        if (settlement == null || settlement.tripId != tripId) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        val now = clock.instant()
        val expiresAt = settlement.preparationLockExpiresAt
        if (settlement.isDeleted() ||
            settlement.status != SettlementStatus.DRAFT ||
            settlement.preparationLockOwnerTripMemberId != admin.tripMemberId ||
            settlement.preparationLockToken != lockToken ||
            expiresAt == null ||
            !expiresAt.isAfter(now)
        ) {
            throw BusinessException(SettlementErrorCode.PREPARATION_INVALID)
        }

        val extended = maxOf(expiresAt, now.plus(SettlementPreparationResult.DURATION).truncatedTo(ChronoUnit.SECONDS))
        settlementRepository.extendPreparationLock(settlementId, extended)
        return extended
    }
}
