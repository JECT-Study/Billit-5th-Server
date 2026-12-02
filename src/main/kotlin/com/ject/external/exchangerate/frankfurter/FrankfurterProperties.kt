package com.ject.external.exchangerate.frankfurter

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 사용자 요청([request])과 일일 수집([collection])은 timeout을 따로 둡니다. 사용자 요청은 요청 스레드를 오래 잡지 않도록 짧게,
 * 일일 수집은 백그라운드 작업이므로 더 길게 설정합니다.
 */
@ConfigurationProperties("app.exchange-rate.frankfurter")
class FrankfurterProperties(
    val source: String,
    val baseUrl: String,
    val request: Timeouts,
    val collection: Timeouts,
) {
    init {
        require(source.matches(Regex("[A-Z][A-Z0-9_]*"))) { "환율 제공 기관은 대문자로 입력해야 합니다." }
    }

    class Timeouts(
        val connectTimeout: Duration,
        val readTimeout: Duration,
    ) {
        init {
            require(!connectTimeout.isZero && !connectTimeout.isNegative) { "연결 타임아웃은 0보다 커야 합니다." }
            require(!readTimeout.isZero && !readTimeout.isNegative) { "응답 타임아웃은 0보다 커야 합니다." }
        }
    }
}
