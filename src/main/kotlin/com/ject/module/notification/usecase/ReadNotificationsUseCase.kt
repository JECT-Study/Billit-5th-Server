package com.ject.module.notification.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.notification.domain.Notification
import com.ject.module.notification.domain.NotificationRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 알림함의 알림을 읽음으로 바꿉니다.
 *
 * 알림함 목록을 조회해도 읽음 상태는 바뀌지 않습니다. 읽음은 목록과 같이 받은 지 [Notification.RETENTION]이 지나지 않은 알림만 바꿉니다.
 */
@Service
class ReadNotificationsUseCase(
    private val notificationRepository: NotificationRepository,
    private val clock: Clock,
) {
    /**
     * 회원이 누른 알림 하나를 읽음으로 바꿉니다. 이미 읽은 알림이면 읽은 시각을 바꾸지 않고 성공합니다.
     *
     * 알림이 없거나, 다른 회원의 알림이거나, 받은 지 [Notification.RETENTION]이 지났으면 알림의 존재를 알리지 않도록 같은 404로 응답합니다.
     */
    @Transactional
    fun read(
        memberId: Long,
        notificationId: Long,
    ) {
        val now = clock.instant()
        if (!notificationRepository.markRead(notificationId, memberId, now.minus(Notification.RETENTION), now)) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
    }

    /** 회원이 지금까지 받은 알림을 모두 읽음으로 바꿉니다. UPDATE가 실행된 뒤에 저장된 알림은 읽지 않은 알림으로 남습니다. */
    @Transactional
    fun readAll(memberId: Long) {
        val now = clock.instant()
        notificationRepository.markAllRead(memberId, now.minus(Notification.RETENTION), now)
    }
}
