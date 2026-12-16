package com.ject.module.notification.presentation

import com.ject.module.expense.event.ExpenseCreated
import com.ject.module.notification.event.MarketingPushAgreed
import com.ject.module.notification.usecase.CreateNotificationsUseCase
import com.ject.module.settlement.event.SettlementCanceled
import com.ject.module.settlement.event.SettlementConfirmed
import com.ject.module.settlement.event.TransferReceived
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 정산과 지출의 처리가 커밋된 뒤 별도 스레드에서 알림을 저장합니다. 원인 처리가 롤백되면 실행하지 않습니다.
 *
 * 알림 저장이 실패해도 원인 처리는 이미 커밋됐으므로 되돌리지 않고, 실패를 한 번 기록한 뒤 다시 시도하지 않습니다.
 * 서버가 커밋과 알림 저장 사이에 종료되면 그 알림은 저장하지 않습니다.
 */
@Component
class NotificationEventListener(
    private val createNotificationsUseCase: CreateNotificationsUseCase,
) {
    @Async("eventExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: SettlementConfirmed) {
        runCatching {
            createNotificationsUseCase.settlementRequested(event.tripId, event.settlementId, event.transferTripMemberIds)
        }.onFailure {
            log.error(it) { "event=notification_create_failed type=SETTLEMENT_REQUESTED settlementId=${event.settlementId}" }
        }
    }

    @Async("eventExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: SettlementCanceled) {
        runCatching {
            createNotificationsUseCase.settlementCanceled(event.tripId, event.settlementId, event.transferTripMemberIds)
        }.onFailure {
            log.error(it) { "event=notification_create_failed type=SETTLEMENT_CANCELED settlementId=${event.settlementId}" }
        }
    }

    @Async("eventExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: TransferReceived) {
        runCatching {
            createNotificationsUseCase.transferReceived(
                event.tripId,
                event.settlementId,
                event.senderTripMemberId,
                event.receiverTripMemberId,
            )
        }.onFailure {
            log.error(it) { "event=notification_create_failed type=TRANSFER_RECEIVED transferId=${event.transferId}" }
        }
    }

    @Async("eventExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: ExpenseCreated) {
        runCatching {
            createNotificationsUseCase.expenseCreated(
                event.tripId,
                event.expenseId,
                event.createdByTripMemberId,
                event.payerTripMemberId,
                event.shareTripMemberIds,
            )
        }.onFailure {
            log.error(it) { "event=notification_create_failed type=EXPENSE_CREATED expenseId=${event.expenseId}" }
        }
    }

    @Async("eventExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: MarketingPushAgreed) {
        runCatching {
            createNotificationsUseCase.marketingAgreed(event.memberId)
        }.onFailure {
            log.error(it) { "event=notification_create_failed type=MARKETING_AGREED memberId=${event.memberId}" }
        }
    }

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
