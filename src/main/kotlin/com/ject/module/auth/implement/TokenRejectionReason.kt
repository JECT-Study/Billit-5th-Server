package com.ject.module.auth.implement

import org.springframework.security.oauth2.jwt.JwtValidationException

/**
 * 토큰을 거절한 이유를 로그에 남길 값으로 바꿉니다. 만료와 클레임 오류는 검증기의 설명을, 그 밖의 오류는 원인 예외의 이름을 씁니다.
 *
 * 해석 오류의 메시지에는 토큰 내용이 섞일 수 있어 쓰지 않습니다.
 */
fun Throwable.tokenRejectionReason(): String {
    val causes = generateSequence(this) { it.cause }
    val validationErrors = causes.filterIsInstance<JwtValidationException>().firstOrNull()?.errors
    return validationErrors?.joinToString { it.description.orEmpty() } ?: causes.last().javaClass.simpleName
}
