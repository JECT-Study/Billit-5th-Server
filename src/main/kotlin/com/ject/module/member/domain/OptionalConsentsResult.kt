package com.ject.module.member.domain

/** 회원의 선택 동의 세 항목의 현재 동의 여부입니다. 동의 기록이 없는 항목은 `false`입니다. */
data class OptionalConsentsResult(
    val overseasTransferAgreed: Boolean,
    val usageAnalyticsAgreed: Boolean,
    val errorAnalyticsAgreed: Boolean,
) {
    companion object {
        fun from(agreements: Map<PolicyType, Boolean>): OptionalConsentsResult =
            OptionalConsentsResult(
                overseasTransferAgreed = agreements[PolicyType.OCR] == true,
                usageAnalyticsAgreed = agreements[PolicyType.USAGE_ANALYTICS] == true,
                errorAnalyticsAgreed = agreements[PolicyType.ERROR_ANALYTICS] == true,
            )
    }
}
