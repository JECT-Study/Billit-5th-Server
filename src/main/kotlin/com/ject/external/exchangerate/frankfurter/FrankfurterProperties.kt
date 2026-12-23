package com.ject.external.exchangerate.frankfurter

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * timeout은 매시간 기준 환율 수집만 씁니다. 결제일 기준 환율 조회는 고시 기관을 호출하지 않으므로 응답 대기를 늘려도 사용자 요청은 느려지지 않습니다.
 * [connectTimeout]은 TCP 연결과 HTTPS 연결 준비의 상한이고, [readTimeout]은 연결 시간을 포함해 요청을 시작한 때부터 응답을 받을 때까지의 상한입니다.
 * 수집은 예약 작업 스레드에서 통화 4개를 차례로 조회하므로 한 번의 수집은 최대 4 x [readTimeout] 동안 그 스레드를 씁니다.
 */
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
