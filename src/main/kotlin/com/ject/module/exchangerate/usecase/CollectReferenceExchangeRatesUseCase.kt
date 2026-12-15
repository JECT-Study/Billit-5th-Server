package com.ject.module.exchangerate.usecase

import com.ject.module.exchangerate.domain.ExchangeCurrency
import com.ject.module.exchangerate.domain.ReferenceExchangeRateRepository
import com.ject.module.exchangerate.usecase.port.ReferenceRateProviderPort
import com.ject.module.exchangerate.usecase.port.ReferenceRateProviderUnavailableException
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.ZoneId

/**
 * 고시 기관의 최근 기준 환율을 고시 기준일의 행으로 저장해, 결제일 기준 환율 조회가 고시 기관을 호출하지 않게 합니다.
 *
 * 고시 기관을 호출하는 동안 DB 트랜잭션을 열어 두지 않도록 트랜잭션 없이 실행합니다. 행 저장은 Repository 호출 하나로 끝납니다.
 */
@Service
class CollectReferenceExchangeRatesUseCase(
    private val referenceExchangeRateRepository: ReferenceExchangeRateRepository,
    private val referenceRateProviderPort: ReferenceRateProviderPort,
    private val clock: Clock,
) {
    /**
     * 서버 날짜(`Asia/Seoul`)를 조회 날짜로 통화마다 최근 고시값을 요청해, 고시 기관이 반환한 기준일의 행으로 저장합니다.
     *
     * 1. 조회 날짜에 고시가 없으면 고시 기관은 그 이전의 최근 고시값을 줍니다. 조회 날짜가 아니라 반환한 기준일로 저장합니다.
     * 2. 같은 기준일의 행이 이미 있으면 저장하지 않고 바꾸지 않습니다. 서버 여러 대가 같은 시각에 수집해도 한 행만 남습니다.
     * 3. 고시값이 없으면 그 통화는 저장하지 않고 다음 통화로 넘어갑니다.
     * 4. 고시 기관이 장애나 타임아웃으로 응답하지 않으면 남은 통화의 수집을 중단합니다.
     *    저장한 통화의 행은 남기며 실패한 통화와 원인은 로그로 남깁니다. 다음 실행에서 모든 통화를 다시 요청합니다.
     */
    fun collect() {
        val provider = referenceRateProviderPort.provider
        val requestDate = clock.instant().atZone(SEOUL).toLocalDate()

        for (currency in ExchangeCurrency.entries.map { it.name }) {
            val published =
                try {
                    referenceRateProviderPort.fetch(currency, requestDate)
                } catch (exception: ReferenceRateProviderUnavailableException) {
                    log.warn {
                        "event=reference_rate_collection_failed provider=$provider requestDate=$requestDate currency=$currency reason=PROVIDER_UNAVAILABLE"
                    }
                    return
                }

            if (published == null) {
                log.warn {
                    "event=reference_rate_collection_incomplete provider=$provider requestDate=$requestDate currency=$currency reason=NOT_PUBLISHED"
                }
                continue
            }
            referenceExchangeRateRepository.saveIfAbsent(provider, currency, published.baseDate, published.rate, clock.instant())
        }
    }

    companion object {
        private val log = KotlinLogging.logger {}
        private val SEOUL = ZoneId.of("Asia/Seoul")
    }
}
