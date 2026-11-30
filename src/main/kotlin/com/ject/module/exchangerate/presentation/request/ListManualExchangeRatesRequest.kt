package com.ject.module.exchangerate.presentation.request

import com.ject.module.exchangerate.domain.ExchangeCurrency
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.format.annotation.DateTimeFormat
import java.time.LocalDate

/**
 * 내 환율 목록 조회 요청입니다. `currency`를 생략하면 모든 통화의, `exchangeDate`를 생략하면 모든 환전 날짜의 기록을 조회합니다.
 * `exchangeDate`는 `yyyy-MM-dd` 형식만 받습니다.
 */
data class ListManualExchangeRatesRequest(
    val currency: ExchangeCurrency? = null,
    @field:DateTimeFormat(pattern = DATE_PATTERN)
    val exchangeDate: LocalDate? = null,
    @field:Min(0)
    val page: Int = 0,
    @field:Min(1)
    @field:Max(100)
    val size: Int = 20,
) {
    companion object {
        /** 엄격한 형식이라 `2026-1-5`나 없는 날짜 `2026-02-30`은 받지 않습니다. */
        private const val DATE_PATTERN = "yyyy-MM-dd"
    }
}
