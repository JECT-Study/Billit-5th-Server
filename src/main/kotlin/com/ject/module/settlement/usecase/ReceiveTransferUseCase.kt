package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.settlement.domain.ReceiptConfirmationResult
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.event.TransferReceived
import com.ject.module.settlement.implement.SettlementCompleter
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit

/** 송금 관계의 수령인이 앱 밖에서 돈을 받은 뒤 수령을 확인하고, 확인할 수 있는 송금이 모두 확인되면 정산을 완료합니다. */
@Service
class ReceiveTransferUseCase(
    private val tripRepository: TripRepository,
    private val settlementRepository: SettlementRepository,
    private val settlementCompleter: SettlementCompleter,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /**
     * 1. 정산 행을 잠그며, 정산이 없거나 이 여행의 정산이 아니면 404입니다. 여행이 삭제됐어도 정산이 있으면 진행합니다.
     *    같은 정산의 수령 확인, 발행, 취소와 회원 탈퇴는 모두 이 행 잠금을 먼저 얻으므로 한 번에 하나만 진행하고, 아래 판단은 잠금을 얻은 뒤의 상태로 합니다.
     * 2. 잠금을 얻은 뒤 참여자를 읽으며, 요청한 회원이 이 여행의 참여자가 아니면 403입니다.
     * 3. 송금 관계가 없거나 이 정산의 송금 관계가 아니면 404, 요청한 회원이 그 송금의 수령인이 아니면 관리자나 송금인이어도 403입니다.
     * 4. 수령인이 여행을 나갔거나 탈퇴했거나, 정산이 정산중(`IN_PROGRESS`)이 아니거나, 이미 수령을 확인한 송금이면
     *    409 `SETTLEMENT_RECEIPT_NOT_ALLOWED`입니다. 수령 확인은 되돌리거나 다시 기록하지 않습니다.
     * 5. 수령 확인 시각을 기록합니다.
     * 6. 수령을 확인하지 않은 송금 중 수령인이 참여 중인 회원(`MEMBER`)인 송금이 남지 않으면 정산을 `COMPLETED`로 바꿉니다.
     *    수령인이 나갔거나 탈퇴한 미확인 송금은 확인할 수 없으므로 완료 판단에서 뺍니다. 송금인의 상태는 보지 않습니다.
     *    완료하면 탈퇴 회원의 송금 관계와 금액을 바로 지우고 `records_deleted_at`을 기록합니다([SettlementCompleter]).
     *
     * 7. [TransferReceived]를 발행합니다. 송금인에게 보낼 알림은 커밋한 뒤 따로 저장하므로, 알림 처리가 실패해도 수령 확인은 되돌리지 않습니다.
     *
     * 5와 6은 한 트랜잭션에서 함께 반영되며, 하나라도 실패하면 모두 롤백합니다.
     * 참여자 상태는 정산 행 잠금 뒤에 읽으므로, 잠금을 기다리는 동안 커밋된 탈퇴도 반영합니다.
     */
    @Transactional
    fun receive(
        memberId: Long,
        tripId: Long,
        settlementId: Long,
        transferId: Long,
    ): ReceiptConfirmationResult {
        val settlement = settlementRepository.findSettlementForUpdate(settlementId)
        if (settlement == null || settlement.tripId != tripId) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        val participants = tripRepository.findParticipants(tripId)
        val requester = participants.firstOrNull { it.memberId == memberId } ?: throw BusinessException(CommonErrorCode.FORBIDDEN)
        val transfer = settlementRepository.findTransfer(transferId)
        if (transfer == null || transfer.settlementId != settlementId) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        if (transfer.receiverTripMemberId != requester.tripMemberId) {
            throw BusinessException(CommonErrorCode.FORBIDDEN)
        }
        if (requester.status != TripMemberStatus.MEMBER ||
            settlement.isDeleted() ||
            settlement.status != SettlementStatus.IN_PROGRESS ||
            transfer.receivedAt != null
        ) {
            throw BusinessException(SettlementErrorCode.RECEIPT_NOT_ALLOWED)
        }

        // DB는 마이크로초까지 저장하므로, 응답의 수령 확인 시각이 저장한 값과 같도록 저장 전에 맞춥니다.
        val receivedAt = clock.instant().truncatedTo(ChronoUnit.MICROS)
        settlementRepository.recordTransferReceipt(transferId, receivedAt)

        val status =
            if (settlementCompleter.completeIfSettled(settlementId, participants, receivedAt)) {
                SettlementStatus.COMPLETED
            } else {
                SettlementStatus.IN_PROGRESS
            }
        eventPublisher.publishEvent(
            TransferReceived(
                tripId = tripId,
                settlementId = settlementId,
                transferId = transferId,
                senderTripMemberId = transfer.senderTripMemberId,
                receiverTripMemberId = transfer.receiverTripMemberId,
            ),
        )
        return ReceiptConfirmationResult(
            transferId = transferId,
            receivedAt = receivedAt,
            settlementId = settlementId,
            status = status,
        )
    }
}
