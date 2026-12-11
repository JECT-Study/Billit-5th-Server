package com.ject.module.notification.usecase

import com.ject.module.notification.domain.Notification
import com.ject.module.notification.domain.NotificationRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 받은 지 [Notification.RETENTION]이 지난 알림을 지웁니다. 알림함 조회는 이 배치와 관계없이 기간이 지난 알림을 빼고 보여 줍니다. */
@Service
class DeleteExpiredNotificationsUseCase(
    private val notificationRepository: NotificationRepository,
    private val clock: Clock,
) {
    @Transactional
    fun delete() {
        val deletedCount = notificationRepository.deleteCreatedBefore(clock.instant().minus(Notification.RETENTION))
        log.info { "event=expired_notifications_deleted count=$deletedCount" }
    }

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
