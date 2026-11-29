package com.ject.module.exchangerate.domain

import java.time.Instant
import java.time.LocalDate

interface ReferenceExchangeRateCollectionRepository {
    /** [from]부터 [to]까지의 날짜 중 수집을 마친 날짜를 반환합니다. */
    fun findCompletedRateDates(
        provider: String,
        from: LocalDate,
        to: LocalDate,
    ): Set<LocalDate>

    /**
     * [rateDate]의 수집 실행권을 얻고, 얻었으면 `true`를 반환합니다. 실행권은 [leaseExpiresAt]까지 유지합니다.
     *
     * 수집을 마친 날짜이거나 다른 실행의 실행권이 [now]에 만료되지 않았으면 `false`입니다. 같은 날짜를 동시에 요청해도 한 요청만 `true`입니다.
     * 고시 기관을 호출하는 동안 트랜잭션을 열어 두지 않도록 UseCase에 트랜잭션을 두지 않고 이 메서드 하나로 끝냅니다.
     */
    fun acquireLease(
        provider: String,
        rateDate: LocalDate,
        leaseExpiresAt: Instant,
        now: Instant,
    ): Boolean

    /** [rateDate]의 수집 완료를 [now]로 기록하고, 기록했으면 `true`를 반환합니다. 이미 완료했으면 바꾸지 않고 `false`입니다. */
    fun complete(
        provider: String,
        rateDate: LocalDate,
        now: Instant,
    ): Boolean
}
