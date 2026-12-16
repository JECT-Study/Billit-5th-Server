package com.ject.module.member.domain

enum class PolicyType {
    TERMS,
    PRIVACY,
    MARKETING,
    OCR,
    AGE,
    USAGE_ANALYTICS,
    ERROR_ANALYTICS,
    ;

    companion object {
        /**
         * 가입 화면에서 동의받는 약관 종류입니다.
         * 개인정보 처리방침은 동의 항목이 아니고, 만 18세 확인은 `isAgeEligible`로 받으며, 마케팅 수신 동의는 가입 때 받지 않습니다.
         */
        val SIGNUP_TYPES: Set<PolicyType> = setOf(TERMS, OCR, USAGE_ANALYTICS, ERROR_ANALYTICS)

        /** 가입 뒤 설정에서 철회하거나 다시 동의할 수 있는 선택 동의 종류입니다. 마케팅 수신 동의는 알림 설정에서 바꿉니다. */
        val OPTIONAL_TYPES: Set<PolicyType> = setOf(OCR, USAGE_ANALYTICS, ERROR_ANALYTICS)
    }
}
