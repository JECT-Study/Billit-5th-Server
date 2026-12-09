package com.ject.module.member.domain

/** 가입 완료 입력입니다. */
data class CompleteRegistrationCommand(
    val agreements: List<PolicyAgreement>,
    val platform: PlatformType,
    val appVersion: String,
) {
    /** 약관 버전 하나에 대한 동의 여부입니다. */
    data class PolicyAgreement(
        val policyId: Long,
        val agreed: Boolean,
    )
}
