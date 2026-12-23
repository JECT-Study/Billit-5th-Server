package com.ject.module.notification.presentation.request

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.ject.module.member.domain.PlatformType
import jakarta.validation.constraints.AssertTrue

/**
 * 알림 설정 수정 요청입니다. 모든 설정은 선택이고 `null`을 보내면 거절합니다. 생략한 필드만 `null`로 남아 기존 값을 유지합니다.
 *
 * 마케팅 알림 설정은 광고성 정보 수신 동의이므로 [isMarketingPushEnabled]를 보낼 때 동의 이력에 남길 [platform]과 [appVersion]도 필요합니다.
 */
data class UpdateNotificationSettingsRequest(
    @param:JsonSetter(nulls = Nulls.FAIL)
    val isSettlementPushEnabled: Boolean? = null,
    @param:JsonSetter(nulls = Nulls.FAIL)
    val isReceivedPushEnabled: Boolean? = null,
    @param:JsonSetter(nulls = Nulls.FAIL)
    val isExpensePushEnabled: Boolean? = null,
    @param:JsonSetter(nulls = Nulls.FAIL)
    val isMarketingPushEnabled: Boolean? = null,
    val platform: PlatformType? = null,
    val appVersion: String? = null,
) {
    @get:JsonIgnore
    @get:AssertTrue
    val isDeviceValid: Boolean
        get() =
            isMarketingPushEnabled == null ||
                (platform != null && appVersion != null && appVersion.length in 1..APP_VERSION_MAX_LENGTH && appVersion.isNotBlank())

    companion object {
        /** `member_consent.app_version`의 최대 길이입니다. */
        private const val APP_VERSION_MAX_LENGTH = 20
    }
}
