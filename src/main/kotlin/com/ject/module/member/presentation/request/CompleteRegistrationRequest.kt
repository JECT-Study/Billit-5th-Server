package com.ject.module.member.presentation.request

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.ject.module.member.domain.PlatformType
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/**
 * 가입 완료 요청입니다.
 *
 * 닉네임은 받지 않고 서버가 임의 닉네임을 부여합니다.
 * [platform]과 [appVersion]은 동의 이력에 남길 동의 기기와 앱 버전입니다.
 * 목록 안의 `null`도 받지 않습니다.
 * 만 18세 이상만 가입할 수 있어 [isAgeEligible]이 true여야 합니다.
 */
data class CompleteRegistrationRequest(
    @param:JsonSetter(contentNulls = Nulls.FAIL)
    @field:Valid
    val agreements: List<Agreement>,
    val platform: PlatformType,
    @field:Size(min = 1, max = APP_VERSION_MAX_LENGTH)
    @field:Pattern(regexp = NOT_BLANK_PATTERN)
    val appVersion: String,
    @field:NotNull
    @field:AssertTrue
    val isAgeEligible: Boolean?,
) {
    data class Agreement(
        /** 가입 정보 조회에서 받은 약관 버전 식별자입니다. */
        @field:Pattern(regexp = TERMS_ID_PATTERN)
        val termsId: String,
        @field:NotNull
        val isAgreed: Boolean?,
    )

    companion object {
        /** 약관 번호를 십진수 문자열로 받습니다. 약관 번호의 자릿수 안에서만 허용합니다. */
        private const val TERMS_ID_PATTERN = "[0-9]{1,18}"

        /** 공백이 아닌 문자를 하나 이상 포함합니다. 값이 없으면 검사하지 않습니다. */
        private const val NOT_BLANK_PATTERN = "(?s).*\\S.*"

        /** `member_consent.app_version`의 최대 길이입니다. */
        private const val APP_VERSION_MAX_LENGTH = 20
    }
}
