package com.ject.external.exchangerate.frankfurter

import com.ject.external.exchangerate.ExchangeRateClient
import io.micrometer.observation.ObservationRegistry
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.net.http.HttpClient
import java.time.Clock

@Configuration
@EnableConfigurationProperties(FrankfurterProperties::class)
class FrankfurterConfig {
    @Bean
    fun exchangeRateClient(
        properties: FrankfurterProperties,
        clock: Clock,
        observationRegistry: ObservationRegistry,
    ): ExchangeRateClient {
        val httpClient = HttpClient.newBuilder().connectTimeout(properties.connectTimeout).build()
        val requestFactory = JdkClientHttpRequestFactory(httpClient)
        requestFactory.setReadTimeout(properties.readTimeout)
        val restClient =
            RestClient
                .builder()
                .observationRegistry(observationRegistry)
                .baseUrl(properties.baseUrl)
                .requestFactory(requestFactory)
                .build()
        return FrankfurterExchangeRateClient(restClient, properties.source, clock)
    }
}
