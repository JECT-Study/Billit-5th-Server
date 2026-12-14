package com.ject.module.notification.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.member.domain.MemberRepository
import com.ject.module.notification.domain.NotificationSettingRepository
import com.ject.module.notification.domain.NotificationSettings
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 회원의 알림 종류별 푸시 수신 설정을 바꿉니다. `null`인 설정은 유지하며, 모두 `null`이면 바꾸지 않고 현재 설정을 반환합니다.
 *
 * 설정은 회원 계정에 저장하므로 회원이 로그인한 모든 기기에 같이 적용됩니다.
 *
 * 요청 내용과 관계없이 먼저 회원 행을 공유 잠금으로 잠급니다. 탈퇴도 회원 행을 먼저 잠그므로, 탈퇴가 설정을 지운 뒤 설정 행이 다시 생기지 않습니다.
 * 탈퇴한 회원이면 모든 설정이 `null`인 요청도 401 `COMMON_UNAUTHORIZED`입니다.
 */
@Service
class UpdateNotificationSettingsUseCase(
    private val memberRepository: MemberRepository,
    private val notificationSettingRepository: NotificationSettingRepository,
    private val clock: Clock,
) {
    @Transactional
    fun update(
        memberId: Long,
        settlementPushEnabled: Boolean?,
        receivedPushEnabled: Boolean?,
        expensePushEnabled: Boolean?,
    ): NotificationSettings {
        if (!memberRepository.lockIfNotWithdrawn(memberId)) {
            throw BusinessException(CommonErrorCode.UNAUTHORIZED)
        }
        if (settlementPushEnabled == null && receivedPushEnabled == null && expensePushEnabled == null) {
            return notificationSettingRepository.find(memberId)
        }
        return notificationSettingRepository.update(
            memberId = memberId,
            settlementPushEnabled = settlementPushEnabled,
            receivedPushEnabled = receivedPushEnabled,
            expensePushEnabled = expensePushEnabled,
            updatedAt = clock.instant(),
        )
    }
}
