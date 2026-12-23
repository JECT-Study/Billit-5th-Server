package com.ject.module.notification.domain

import java.time.Instant

/** 알림함 한 페이지입니다. [Item.isTripAvailable]은 여행이 삭제되지 않았고 받은 회원이 그 여행에 참여 중일 때 `true`입니다. */
data class NotificationListResult(
    val items: List<Item>,
    val totalElements: Long,
    val hasNext: Boolean,
) {
    data class Item(
        val notificationId: Long,
        val type: NotificationType,
        val message: String,
        val tripId: Long?,
        val settlementId: Long?,
        val expenseId: Long?,
        val isTripAvailable: Boolean,
        val isRead: Boolean,
        val createdAt: Instant,
    )
}
