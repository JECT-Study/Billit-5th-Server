package com.ject.module.exchangerate.domain

import java.time.LocalDate

/**
 * 고시 기관에서 받은 기준 환율을 `reference_exchange_rate`에 저장할 수 있는지 판단합니다. 결제일 기준 환율 조회와 일일 수집이 같은 기준을 씁니다.
 *
 * 결제일에 아직 고시되지 않았을 수 있는 최근 날짜의 이전 고시값을 저장하면, 나중에 그 날짜의 고시값이 나와도 저장한 행이 바뀌지 않기 때문에 저장 조건을 둡니다.
 */
object ReferenceRateStoragePolicy {
    private const val MAX_FALLBACK_DAYS = 7L
    private const val MIN_DAYS_BEFORE_STORING_FALLBACK = 2L

    /** [baseDate]가 [rateDate]보다 7일을 넘게 이르지 않으면 `true`입니다. 넘으면 고시값이 없는 것으로 봅니다. */
    fun isWithinFallbackRange(
        rateDate: LocalDate,
        baseDate: LocalDate,
    ): Boolean = !baseDate.isBefore(rateDate.minusDays(MAX_FALLBACK_DAYS))

    /** 기준일이 [rateDate]와 같거나 [rateDate]가 서버 날짜 [today]보다 2일 이상 이전이면 `true`입니다. */
    fun shouldStore(
        rateDate: LocalDate,
        baseDate: LocalDate,
        today: LocalDate,
    ): Boolean = baseDate == rateDate || !rateDate.isAfter(today.minusDays(MIN_DAYS_BEFORE_STORING_FALLBACK))
}
