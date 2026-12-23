package com.ject.module.trip.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("app.trip.confirmation")
class TripConfirmationProperties(
    /** 여행 확정이 여행 행 잠금을 기다리는 최대 시간입니다. 넘으면 서버는 503을 반환합니다. */
    val lockTimeout: Duration,
) {
    init {
        require(lockTimeout.toMillis() > 0) { "여행 확정의 잠금 대기 상한은 1ms 이상이어야 합니다." }
    }
}
