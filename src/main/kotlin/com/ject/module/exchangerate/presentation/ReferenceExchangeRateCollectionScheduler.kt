package com.ject.module.exchangerate.presentation

import com.ject.module.exchangerate.usecase.CollectReferenceExchangeRatesUseCase
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 매시간 최근 기준 환율을 수집합니다. 실행 주기는 `app.exchange-rate.collection.cron`에서 정합니다. */
@Component
class ReferenceExchangeRateCollectionScheduler(
    private val collectReferenceExchangeRatesUseCase: CollectReferenceExchangeRatesUseCase,
) {
    @Scheduled(cron = "\${app.exchange-rate.collection.cron}", zone = "Asia/Seoul")
    fun collect() {
        collectReferenceExchangeRatesUseCase.collect()
    }
}
