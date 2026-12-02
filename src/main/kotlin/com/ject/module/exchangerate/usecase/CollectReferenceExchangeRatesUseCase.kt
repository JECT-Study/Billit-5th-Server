package com.ject.module.exchangerate.usecase

import com.ject.global.error.BusinessException
import com.ject.module.exchangerate.domain.ExchangeCurrency
import com.ject.module.exchangerate.domain.ExchangeRateErrorCode
import com.ject.module.exchangerate.domain.ReferenceExchangeRateCollectionRepository
import com.ject.module.exchangerate.domain.ReferenceExchangeRateRepository
import com.ject.module.exchangerate.domain.ReferenceRateStoragePolicy
import com.ject.module.exchangerate.usecase.port.ReferenceRateProviderPort
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

/**
 * 수집 대상 날짜의 기준 환율을 미리 저장해, 사용자가 결제일을 요청할 때 고시 기관을 호출하지 않게 합니다.
 *
 * 고시 기관을 호출하는 동안 DB 트랜잭션을 열어 두지 않도록 트랜잭션 없이 실행합니다. 실행권 획득, 행 저장과 완료 기록은 각각 Repository 호출 하나로 끝납니다.
 */
@Service
class CollectReferenceExchangeRatesUseCase(
    private val referenceExchangeRateRepository: ReferenceExchangeRateRepository,
    private val referenceExchangeRateCollectionRepository: ReferenceExchangeRateCollectionRepository,
    @param:Qualifier("collectionReferenceRateProvider") private val referenceRateProviderPort: ReferenceRateProviderPort,
    private val clock: Clock,
) {
    /**
     * 서버 날짜(`Asia/Seoul`)의 하루 전부터 14일 전까지 중 수집을 마치지 않은 날짜를 오래된 날짜부터 수집합니다.
     *
     * 1. 날짜마다 수집 실행권을 얻습니다. 얻지 못하면 수집을 마쳤거나 다른 실행이 수집 중이므로 건너뜁니다.
     * 2. 저장하지 않은 통화만 고시 기관에 요청하고, [ReferenceRateStoragePolicy]의 조건을 만족하면 저장합니다.
     * 3. 지원 통화의 행이 모두 있으면 완료를 기록합니다. 고시값이 없거나 저장 조건을 만족하지 않은 날짜는 다음 실행에서 다시 수집합니다.
     * 4. 고시 기관이 장애나 타임아웃으로 응답하지 않으면 그 날짜의 완료를 기록하지 않고 남은 날짜의 수집을 중단합니다.
     *    저장한 통화의 행은 남기며 실패한 날짜, 통화와 원인은 로그로 남깁니다.
     */
    fun collect() {
        val provider = referenceRateProviderPort.provider
        val today = clock.instant().atZone(SEOUL).toLocalDate()
        val firstDate = today.minusDays(COLLECTION_DAYS)
        val completed = referenceExchangeRateCollectionRepository.findCompletedRateDates(provider, firstDate, today.minusDays(1))

        for (rateDate in (0 until COLLECTION_DAYS).map { firstDate.plusDays(it) }) {
            if (rateDate in completed) {
                continue
            }
            val now = clock.instant()
            if (!referenceExchangeRateCollectionRepository.acquireLease(provider, rateDate, now.plus(LEASE_DURATION), now)) {
                continue
            }
            if (!collectDate(provider, rateDate, today)) {
                break
            }
        }
    }

    /** 고시 기관이 응답하지 않아 수집을 이어갈 수 없으면 `false`를 반환합니다. */
    private fun collectDate(
        provider: String,
        rateDate: LocalDate,
        today: LocalDate,
    ): Boolean {
        var allStored = true
        for (currency in ExchangeCurrency.entries.map { it.name }) {
            if (referenceExchangeRateRepository.find(provider, currency, rateDate) != null) {
                continue
            }
            val published =
                try {
                    referenceRateProviderPort.fetch(currency, rateDate)
                } catch (exception: BusinessException) {
                    if (exception.errorCode != ExchangeRateErrorCode.PROVIDER_UNAVAILABLE) {
                        throw exception
                    }
                    log.warn {
                        "event=reference_rate_collection_failed provider=$provider rateDate=$rateDate currency=$currency reason=${exception.errorCode.code}"
                    }
                    return false
                }

            if (published == null || !ReferenceRateStoragePolicy.isWithinFallbackRange(rateDate, published.baseDate)) {
                log.warn {
                    "event=reference_rate_collection_incomplete provider=$provider rateDate=$rateDate currency=$currency reason=NOT_PUBLISHED"
                }
                allStored = false
            } else if (ReferenceRateStoragePolicy.shouldStore(rateDate, published.baseDate, today)) {
                referenceExchangeRateRepository.saveIfAbsent(
                    provider,
                    currency,
                    rateDate,
                    published.baseDate,
                    published.rate,
                    clock.instant(),
                )
            } else {
                allStored = false
            }
        }
        if (allStored) {
            referenceExchangeRateCollectionRepository.complete(provider, rateDate, clock.instant())
        }
        return true
    }

    companion object {
        private val log = KotlinLogging.logger {}
        private val SEOUL = ZoneId.of("Asia/Seoul")
        private const val COLLECTION_DAYS = 14L
        private val LEASE_DURATION = Duration.ofMinutes(10)
    }
}
