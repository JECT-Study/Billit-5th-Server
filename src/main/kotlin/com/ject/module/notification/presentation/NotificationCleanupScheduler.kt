package com.ject.module.notification.presentation

import com.ject.module.notification.usecase.DeleteExpiredNotificationsUseCase
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 매일 보관 기간이 지난 알림을 지웁니다. 실행 주기는 `app.notification.cleanup-cron`에서 정합니다. */
@Component
class NotificationCleanupScheduler(
    private val deleteExpiredNotificationsUseCase: DeleteExpiredNotificationsUseCase,
) {
    @Scheduled(cron = "\${app.notification.cleanup-cron}", zone = "Asia/Seoul")
    fun deleteExpired() {
        deleteExpiredNotificationsUseCase.delete()
    }
}
