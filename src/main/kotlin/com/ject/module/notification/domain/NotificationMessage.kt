package com.ject.module.notification.domain

/** 알림 문구입니다. 푸시와 알림함에 같은 문구를 쓰며, 잠금 화면에 보일 수 있으므로 금액을 넣지 않습니다. */
object NotificationMessage {
    /** [actorName]은 받았어요의 수령인이나 지출 등록의 기록자의 표시 이름이며, 정산 요청과 정산 취소에는 쓰지 않습니다. */
    fun of(
        type: NotificationType,
        tripName: String,
        actorName: String?,
    ): String =
        when (type) {
            NotificationType.SETTLEMENT_REQUESTED -> "[$tripName] 정산이 확정됐어요. 내 정산서를 확인해 주세요."
            NotificationType.SETTLEMENT_CANCELED -> "[$tripName] 정산이 취소됐어요."
            NotificationType.TRANSFER_RECEIVED -> "[$tripName] ${checkNotNull(actorName)}님이 받았어요를 눌렀어요."
            NotificationType.EXPENSE_CREATED -> "[$tripName] ${checkNotNull(actorName)}님이 새 지출을 등록했어요."
        }
}
