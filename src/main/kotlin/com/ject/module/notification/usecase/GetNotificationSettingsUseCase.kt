package com.ject.module.notification.usecase

import com.ject.module.member.domain.MemberRepository
import com.ject.module.notification.domain.NotificationSettingRepository
import com.ject.module.notification.domain.NotificationSettings
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 회원의 알림 종류별 푸시 수신 설정을 조회합니다. 설정을 바꾼 적이 없으면 서비스 알림 세 설정은 켜져 있고 마케팅 알림은 꺼져 있습니다. */
@Service
class GetNotificationSettingsUseCase(
    private val notificationSettingRepository: NotificationSettingRepository,
    private val memberRepository: MemberRepository,
) {
    @Transactional(readOnly = true)
    fun get(memberId: Long): NotificationSettings =
        notificationSettingRepository.find(memberId).copy(marketingPushEnabled = memberRepository.isMarketingPushEnabled(memberId))
}
