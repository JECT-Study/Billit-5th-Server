package com.ject.module.notification.presentation.response

import com.ject.module.notification.domain.NotificationType
import java.time.Instant

data class NotificationSummaryResponse(
    val notificationId: String,
    val type: NotificationType,
    val message: String,
    val tripId: String?,
    val settlementId: String?,
    val expenseId: String?,
    val isTripAvailable: Boolean,
    val isRead: Boolean,
    val createdAt: Instant,
)
