package com.ject.module.notification.usecase

import com.ject.module.notification.domain.Notification
import com.ject.module.notification.domain.NotificationRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 알림함 배지에 보여 줄 읽지 않은 알림의 수를 셉니다. 알림함 목록과 같이 받은 지 [Notification.RETENTION]이 지나지 않은 알림만 셉니다. */
@Service
class CountUnreadNotificationsUseCase(
    private val notificationRepository: NotificationRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun count(memberId: Long): Long = notificationRepository.countUnread(memberId, clock.instant().minus(Notification.RETENTION))
}
