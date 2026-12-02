package com.ject.module.exchangerate.infra.client

import com.ject.external.exchangerate.ExchangeRateClient
import com.ject.external.exchangerate.frankfurter.FrankfurterProperties
import com.ject.module.exchangerate.usecase.port.ReferenceRateProviderPort
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * 사용자 요청과 일일 수집은 timeout이 다른 클라이언트를 쓰므로 용도별 Adapter를 따로 만듭니다.
 * 두 Adapter의 호출은 `purpose` 태그(`request`, `collection`)로 구분해 지표를 남깁니다.
 */
@Configuration
class ReferenceRateProviderConfig {
    @Bean
    fun requestReferenceRateProvider(
        @Qualifier("requestExchangeRateClient") client: ExchangeRateClient,
        properties: FrankfurterProperties,
        meterRegistry: MeterRegistry,
    ): ReferenceRateProviderPort = FrankfurterReferenceRateAdapter(client, properties.source, "request", meterRegistry)

    @Bean
    fun collectionReferenceRateProvider(
        @Qualifier("collectionExchangeRateClient") client: ExchangeRateClient,
        properties: FrankfurterProperties,
        meterRegistry: MeterRegistry,
    ): ReferenceRateProviderPort = FrankfurterReferenceRateAdapter(client, properties.source, "collection", meterRegistry)
}
