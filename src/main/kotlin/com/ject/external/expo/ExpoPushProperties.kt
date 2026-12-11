package com.ject.external.expo

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("app.expo-push")
class ExpoPushProperties(
    /** `false`이면 푸시를 보내지 않고 알림함에만 남깁니다. 테스트와 로컬 기본값입니다. */
    val enabled: Boolean,
    /** Expo 계정의 접근 토큰입니다. 비어 있으면 인증 헤더 없이 보냅니다. Expo 프로젝트에서 강화된 보안을 켜면 필요합니다. */
    val accessToken: String,
    val baseUrl: String,
    val connectTimeout: Duration,
    val readTimeout: Duration,
    /** `429`, `5xx`나 응답 없음으로 실패한 요청을 다시 보내기 전에 기다리는 시간입니다. 원소 수가 다시 보내는 횟수입니다. */
    val retryDelays: List<Duration>,
) {
    init {
        require(baseUrl.startsWith("https://") || baseUrl.startsWith("http://")) { "Expo 기본 주소는 http 또는 https 주소여야 합니다." }
        require(!connectTimeout.isNegative && !connectTimeout.isZero && !readTimeout.isNegative && !readTimeout.isZero) {
            "Expo 타임아웃은 0보다 커야 합니다."
        }
    }
}
