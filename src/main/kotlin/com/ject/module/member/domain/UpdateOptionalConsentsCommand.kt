package com.ject.module.member.domain

/**
 * 선택 동의 변경 요청입니다. `null`인 항목은 유지합니다.
 *
 * [platform]과 [appVersion]은 바뀐 동의 이력에 남길 기기 정보이며, 동의 항목을 하나라도 보낼 때만 값이 있습니다.
 */
data class UpdateOptionalConsentsCommand(
    val overseasTransferAgreed: Boolean?,
    val usageAnalyticsAgreed: Boolean?,
    val errorAnalyticsAgreed: Boolean?,
    val platform: PlatformType?,
    val appVersion: String?,
) {
    /** 바꿀 항목의 약관 종류와 요청한 동의 여부입니다. */
    fun requested(): Map<PolicyType, Boolean> =
        listOfNotNull(
            overseasTransferAgreed?.let { PolicyType.OCR to it },
            usageAnalyticsAgreed?.let { PolicyType.USAGE_ANALYTICS to it },
            errorAnalyticsAgreed?.let { PolicyType.ERROR_ANALYTICS to it },
        ).toMap()
}
