package com.ject.external.exchangerate.frankfurter

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** timeout은 사용자 요청과 일일 수집이 함께 씁니다. 사용자 요청이 요청 스레드를 오래 잡지 않는 값으로 설정합니다. */
@ConfigurationProperties("app.exchange-rate.frankfurter")
class FrankfurterProperties(
    val source: String,
    val baseUrl: String,
    val connectTimeout: Duration,
    val readTimeout: Duration,
) {
    init {
        require(source.matches(Regex("[A-Z][A-Z0-9_]*"))) { "환율 제공 기관은 대문자로 입력해야 합니다." }
        require(!connectTimeout.isZero && !connectTimeout.isNegative) { "연결 타임아웃은 0보다 커야 합니다." }
        require(!readTimeout.isZero && !readTimeout.isNegative) { "응답 타임아웃은 0보다 커야 합니다." }
    }
}
