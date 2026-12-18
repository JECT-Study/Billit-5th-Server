package com.ject.module.notification.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.member.domain.ConsentChannel
import com.ject.module.member.domain.ConsentSource
import com.ject.module.member.domain.MemberConsent
import com.ject.module.member.domain.MemberRegistrationRepository
import com.ject.module.member.domain.MemberRepository
import com.ject.module.member.domain.PlatformType
import com.ject.module.member.domain.PolicyType
import com.ject.module.notification.domain.NotificationSettingRepository
import com.ject.module.notification.domain.NotificationSettings
import com.ject.module.notification.domain.PushDeviceRepository
import com.ject.module.notification.event.MarketingPushAgreed
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 회원의 알림 종류별 푸시 수신 설정을 바꿉니다. `null`인 설정은 유지하며, 모두 `null`이면 바꾸지 않고 현재 설정을 반환합니다.
 *
 * 설정은 회원 계정에 저장하므로 회원이 로그인한 모든 기기에 같이 적용됩니다.
 *
 * 요청 내용과 관계없이 먼저 회원 행을 잠급니다. 탈퇴도 회원 행을 먼저 잠그므로, 탈퇴가 설정을 지운 뒤 설정 행이 다시 생기지 않습니다.
 * 탈퇴한 회원이면 모든 설정이 `null`인 요청도 401 `COMMON_UNAUTHORIZED`입니다.
 *
 * 마케팅 알림 설정은 광고성 정보 수신 동의이므로 `notification_setting`이 아니라 회원의 `marketing_push_agreed_at`에 저장하고,
 * 값이 바뀔 때만 같은 트랜잭션에서 `SETTINGS` 경로의 동의 이력을 남깁니다. 같은 값을 다시 보내면 이력도 알림도 만들지 않습니다.
 * 켜서 바뀌었으면 커밋한 뒤 [MarketingPushAgreed]를 처리해 동의 알림을 저장하고 푸시를 보냅니다. 끄는 경우에는 알림을 만들지 않습니다.
 *
 * 요청이 설정을 하나 이상 포함하고 바뀐 뒤 네 설정이 모두 꺼졌으면 같은 트랜잭션에서 그 회원의 모든 기기 토큰을 지웁니다.
 * 설정을 끄는 요청은 회원 행을 배타적으로 잠가, 토큰 등록의 공유 잠금과 순서를 맞춥니다.
 * 토큰을 지우지 못하면 설정 변경도 롤백합니다. 모든 설정이 꺼진 뒤 등록한 토큰은 발송할 때 설정으로 걸러지므로 지우지 않습니다.
 */
@Service
class UpdateNotificationSettingsUseCase(
    private val memberRepository: MemberRepository,
    private val memberRegistrationRepository: MemberRegistrationRepository,
    private val notificationSettingRepository: NotificationSettingRepository,
    private val pushDeviceRepository: PushDeviceRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** [platform]과 [appVersion]은 [marketingPushEnabled]를 보낼 때 동의 이력에 남길 기기 정보입니다. */
    @Transactional
    fun update(
        memberId: Long,
        settlementPushEnabled: Boolean?,
        receivedPushEnabled: Boolean?,
        expensePushEnabled: Boolean?,
        marketingPushEnabled: Boolean? = null,
        platform: PlatformType? = null,
        appVersion: String? = null,
    ): NotificationSettings {
        val mayDisableAll =
            marketingPushEnabled != null || settlementPushEnabled == false || receivedPushEnabled == false || expensePushEnabled == false
        val isLocked =
            if (mayDisableAll) {
                memberRepository.findActiveMemberForUpdate(memberId) != null
            } else {
                memberRepository.lockIfNotWithdrawn(memberId)
            }
        if (!isLocked) {
            throw BusinessException(CommonErrorCode.UNAUTHORIZED)
        }

        if (marketingPushEnabled != null) {
            changeMarketing(memberId, marketingPushEnabled, checkNotNull(platform), appVersion)
        }
        val settings =
            if (settlementPushEnabled == null && receivedPushEnabled == null && expensePushEnabled == null) {
                notificationSettingRepository.find(memberId)
            } else {
                notificationSettingRepository.update(
                    memberId = memberId,
                    settlementPushEnabled = settlementPushEnabled,
                    receivedPushEnabled = receivedPushEnabled,
                    expensePushEnabled = expensePushEnabled,
                    updatedAt = clock.instant(),
                )
            }
        val result = settings.copy(marketingPushEnabled = memberRepository.isMarketingPushEnabled(memberId))
        val hasChange =
            settlementPushEnabled != null || receivedPushEnabled != null || expensePushEnabled != null || marketingPushEnabled != null
        if (hasChange && result.isAllPushDisabled) {
            pushDeviceRepository.deleteDevicesByMemberId(memberId)
        }
        return result
    }

    /** 값이 바뀌었을 때만 동의 이력을 남기고, 켠 경우에만 이벤트를 발행합니다. 현재 마케팅 약관이 없으면 예외를 던져 모두 롤백합니다. */
    private fun changeMarketing(
        memberId: Long,
        enabled: Boolean,
        platform: PlatformType,
        appVersion: String?,
    ) {
        val now = clock.instant()
        val isChanged =
            if (enabled) memberRepository.enableMarketingPush(memberId, now) else memberRepository.disableMarketingPush(memberId, now)
        if (!isChanged) {
            return
        }

        val policy =
            checkNotNull(memberRegistrationRepository.findCurrentPolicy(PolicyType.MARKETING, now)) {
                "현재 마케팅 약관이 없어 마케팅 알림 설정을 바꿀 수 없습니다."
            }
        memberRegistrationRepository.saveConsents(
            listOf(
                MemberConsent(
                    memberId = memberId,
                    policyId = checkNotNull(policy.id),
                    channel = ConsentChannel.PUSH,
                    agreed = enabled,
                    source = ConsentSource.SETTINGS,
                    platform = platform,
                    appVersion = appVersion,
                ),
            ),
        )
        if (enabled) {
            eventPublisher.publishEvent(MarketingPushAgreed(memberId))
        }
    }
}
