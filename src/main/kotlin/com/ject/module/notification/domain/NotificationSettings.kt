package com.ject.module.notification.domain

/**
 * 알림 종류별 푸시 수신 여부입니다. 설정은 푸시에만 적용하며, 꺼도 알림함에는 알림이 쌓입니다.
 *
 * [settlementPushEnabled]는 정산 요청과 정산 취소 알림에 함께 적용합니다.
 */
data class NotificationSettings(
    val settlementPushEnabled: Boolean,
    val receivedPushEnabled: Boolean,
    val expensePushEnabled: Boolean,
) {
    /** [type] 알림의 푸시를 받는지 반환합니다. */
    fun isPushEnabled(type: NotificationType): Boolean =
        when (type) {
            NotificationType.SETTLEMENT_REQUESTED, NotificationType.SETTLEMENT_CANCELED -> settlementPushEnabled
            NotificationType.TRANSFER_RECEIVED -> receivedPushEnabled
            NotificationType.EXPENSE_CREATED -> expensePushEnabled
        }

    companion object {
        /** 설정을 바꾼 적이 없는 회원의 설정입니다. 세 설정 모두 켜져 있습니다. */
        val DEFAULT = NotificationSettings(settlementPushEnabled = true, receivedPushEnabled = true, expensePushEnabled = true)
    }
}
