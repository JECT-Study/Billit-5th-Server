package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.settlement.domain.SettlementCancellationResult
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.event.SettlementCanceled
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 여행 관리자가 수령 확인이 없는 발행 정산을 취소해 포함 지출을 다시 수정하고 정산할 수 있게 합니다. */
@Service
class CancelSettlementUseCase(
    private val tripRepository: TripRepository,
    private val settlementRepository: SettlementRepository,
    private val settlementStatementRepository: SettlementStatementRepository,
    private val expenseRepository: ExpenseRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행의 참여 중인 관리자가 아니면 403입니다.
     * 2. 정산 행을 잠그며, 정산이 없거나 이 여행의 정산이 아니거나 논리 삭제됐으면 404입니다.
     *    수령 확인도 이 행 잠금을 먼저 얻으므로 둘 중 하나만 성공하며, 아래 판단은 잠금을 얻은 뒤의 상태로 합니다.
     * 3. 정산중(`IN_PROGRESS`)이 아니거나 수령을 확인한 송금이 하나라도 있으면 409 `SETTLEMENT_CANCELLATION_NOT_ALLOWED`입니다.
     *    송금 관계가 없어 바로 완료된 정산, 발행 전 준비와 이미 취소한 정산도 여기서 거절합니다.
     * 4. 정산이 점유한 지출을 풀고 정산을 `CANCELED`로 바꾸며 취소 시각을 기록합니다.
     *    포함 지출 스냅샷, 부담액 스냅샷과 송금 관계는 남겨 취소한 정산서를 확정할 때의 내용으로 보여 줍니다.
     *
     * 5. 남겨 둔 송금 관계의 송금인과 수령인으로 [SettlementCanceled]를 발행합니다. 알림 처리가 실패해도 취소는 되돌리지 않습니다.
     *
     * 4의 변경은 한 트랜잭션에서 함께 반영되며, 하나라도 실패하면 모두 롤백합니다.
     */
    @Transactional
    fun cancel(
        memberId: Long,
        tripId: Long,
        settlementId: Long,
    ): SettlementCancellationResult {
        tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val isAdmin =
            tripRepository.findParticipants(tripId).any {
                it.memberId == memberId && it.status == TripMemberStatus.MEMBER && it.role == TripMemberRole.ADMIN
            }
        if (!isAdmin) {
            throw BusinessException(CommonErrorCode.FORBIDDEN)
        }
        val settlement = settlementRepository.findSettlementForUpdate(settlementId)
        if (settlement == null || settlement.tripId != tripId || settlement.isDeleted()) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        if (settlement.status != SettlementStatus.IN_PROGRESS || settlementRepository.existsReceivedTransfer(settlementId)) {
            throw BusinessException(SettlementErrorCode.CANCELLATION_NOT_ALLOWED)
        }

        expenseRepository.releaseSettlementOccupation(settlementId, tripId)
        settlementRepository.cancelSettlement(settlementId, clock.instant())
        eventPublisher.publishEvent(
            SettlementCanceled(
                tripId = tripId,
                settlementId = settlementId,
                transferTripMemberIds =
                    settlementStatementRepository
                        .findTransfers(settlementId)
                        .flatMap { listOf(it.senderTripMemberId, it.receiverTripMemberId) }
                        .toSet(),
            ),
        )
        return SettlementCancellationResult(settlementId = settlementId, status = SettlementStatus.CANCELED)
    }
}
