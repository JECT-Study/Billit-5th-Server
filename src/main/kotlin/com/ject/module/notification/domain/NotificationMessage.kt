package com.ject.module.notification.domain

/** 알림 문구입니다. 푸시와 알림함에 같은 문구를 쓰며, 잠금 화면에 보일 수 있으므로 금액을 넣지 않습니다. */
object NotificationMessage {
    /** [tripName]은 여행의 알림에만 쓰며, 마케팅 수신 동의는 여행이 없어 `null`입니다. [actorName]은 받았어요의 수령인이나 지출 등록의 기록자의 표시 이름이며, 정산 요청과 정산 취소에는 쓰지 않습니다. */
    fun of(
        type: NotificationType,
        tripName: String?,
        actorName: String?,
    ): String =
        when (type) {
            NotificationType.SETTLEMENT_REQUESTED -> "[${checkNotNull(tripName)}] 정산이 확정됐어요. 내 정산서를 확인해 주세요."
            NotificationType.SETTLEMENT_CANCELED -> "[${checkNotNull(tripName)}] 정산이 취소됐어요."
            NotificationType.TRANSFER_RECEIVED -> "[${checkNotNull(tripName)}] ${checkNotNull(actorName)}님이 받았어요를 눌렀어요."
            NotificationType.EXPENSE_CREATED -> "[${checkNotNull(tripName)}] ${checkNotNull(actorName)}님이 새 지출을 등록했어요."
            NotificationType.MARKETING_AGREED -> "광고성 정보 수신 동의가 처리됐어요."
        }
}
