package com.ject.module.notification.usecase

import com.ject.module.notification.domain.NotificationSettingRepository
import com.ject.module.notification.domain.NotificationSettings
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 회원의 알림 종류별 푸시 수신 설정을 조회합니다. 설정을 바꾼 적이 없으면 세 설정 모두 켜져 있습니다. */
@Service
class GetNotificationSettingsUseCase(
    private val notificationSettingRepository: NotificationSettingRepository,
) {
    @Transactional(readOnly = true)
    fun get(memberId: Long): NotificationSettings = notificationSettingRepository.find(memberId)
}
