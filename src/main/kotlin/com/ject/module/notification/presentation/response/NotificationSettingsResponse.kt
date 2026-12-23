package com.ject.module.notification.presentation.response

import com.ject.module.notification.domain.NotificationSettings

data class NotificationSettingsResponse(
    val isSettlementPushEnabled: Boolean,
    val isReceivedPushEnabled: Boolean,
    val isExpensePushEnabled: Boolean,
    val isMarketingPushEnabled: Boolean,
) {
    companion object {
        fun from(settings: NotificationSettings): NotificationSettingsResponse =
            NotificationSettingsResponse(
                isSettlementPushEnabled = settings.settlementPushEnabled,
                isReceivedPushEnabled = settings.receivedPushEnabled,
                isExpensePushEnabled = settings.expensePushEnabled,
                isMarketingPushEnabled = settings.marketingPushEnabled,
            )
    }
}
