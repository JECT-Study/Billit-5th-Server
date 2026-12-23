package com.ject.module.member.presentation.request

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.ject.module.member.domain.PlatformType
import jakarta.validation.constraints.AssertTrue

/**
 * 선택 동의 변경 요청입니다. 동의 항목은 모두 선택이고 `null`을 보내면 거절합니다. 생략한 항목은 유지합니다.
 *
 * 동의 항목을 하나라도 보내면 동의 이력에 남길 [platform]과 [appVersion]도 필요합니다.
 * 마케팅 수신 동의는 알림 설정으로 바꾸므로 이 요청에 정의하지 않습니다.
 */
data class UpdateOptionalConsentsRequest(
    @param:JsonSetter(nulls = Nulls.FAIL)
    val isOverseasTransferAgreed: Boolean? = null,
    @param:JsonSetter(nulls = Nulls.FAIL)
    val isUsageAnalyticsAgreed: Boolean? = null,
    @param:JsonSetter(nulls = Nulls.FAIL)
    val isErrorAnalyticsAgreed: Boolean? = null,
    val platform: PlatformType? = null,
    val appVersion: String? = null,
) {
    @get:JsonIgnore
    @get:AssertTrue
    val isDeviceValid: Boolean
        get() {
            val hasConsent = isOverseasTransferAgreed != null || isUsageAnalyticsAgreed != null || isErrorAnalyticsAgreed != null
            return !hasConsent ||
                (platform != null && appVersion != null && appVersion.length in 1..APP_VERSION_MAX_LENGTH && appVersion.isNotBlank())
        }

    companion object {
        /** `member_consent.app_version`의 최대 길이입니다. */
        private const val APP_VERSION_MAX_LENGTH = 20
    }
}
