package com.ject.external.exchangerate.frankfurter

import com.ject.external.exchangerate.ExchangeRateClient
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
    fun requestExchangeRateClient(
        properties: FrankfurterProperties,
        clock: Clock,
    ): ExchangeRateClient = client(properties, properties.request, clock)

    @Bean
    fun collectionExchangeRateClient(
        properties: FrankfurterProperties,
        clock: Clock,
    ): ExchangeRateClient = client(properties, properties.collection, clock)

    private fun client(
        properties: FrankfurterProperties,
        timeouts: FrankfurterProperties.Timeouts,
        clock: Clock,
    ): ExchangeRateClient {
        val httpClient = HttpClient.newBuilder().connectTimeout(timeouts.connectTimeout).build()
        val requestFactory = JdkClientHttpRequestFactory(httpClient)
        requestFactory.setReadTimeout(timeouts.readTimeout)
        val restClient =
            RestClient
                .builder()
                .baseUrl(properties.baseUrl)
                .requestFactory(requestFactory)
                .build()
        return FrankfurterExchangeRateClient(restClient, properties.source, clock)
    }
}
