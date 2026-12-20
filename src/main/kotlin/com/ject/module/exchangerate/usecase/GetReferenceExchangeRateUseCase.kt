package com.ject.module.exchangerate.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.exchangerate.domain.ExchangeRateErrorCode
import com.ject.module.exchangerate.domain.ReferenceExchangeRateRepository
import com.ject.module.exchangerate.domain.ReferenceExchangeRateResult
import com.ject.module.exchangerate.usecase.port.ReferenceRateProviderPort
import io.github.oshai.kotlinlogging.KotlinLogging
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 결제일의 기준 환율을 조회합니다. 수집해 저장한 행만 읽고 고시 기관을 호출하지 않습니다.
 * 저장한 행을 찾았는지(`hit`)와 못 찾았는지(`miss`)를 `exchange.rate.reference.lookup` 카운터에 기록합니다.
 * 못 찾으면 어느 결제일이 비어 있는지 알 수 있게 통화와 결제일을 로그로 남깁니다.
 *
 * 읽기는 Repository 호출 하나로 끝나므로 트랜잭션 없이 실행합니다.
 */
@Service
class GetReferenceExchangeRateUseCase(
    private val referenceExchangeRateRepository: ReferenceExchangeRateRepository,
    private val referenceRateProviderPort: ReferenceRateProviderPort,
    private val clock: Clock,
    private val meterRegistry: MeterRegistry,
) {
    /**
     * [currency]는 `KRW`가 아닌 외화 코드입니다. 입력 형식은 호출하는 쪽에서 확인합니다.
     *
     * 1. [paidDate]가 UTC+14의 현재 날짜보다 뒤이면 400 `COMMON_INVALID_REQUEST`입니다.
     * 2. 기준일이 [paidDate] 이전 7일 안인 저장한 행 중 기준일이 가장 늦은 행을 반환합니다.
     *    [paidDate]에 고시가 없으면 반환하는 행의 기준일은 [paidDate]보다 이릅니다.
     * 3. 그런 행이 없으면 404 `EXCHANGE_RATE_NOT_PUBLISHED`입니다.
     *
     * 응답의 환율만 소수점 셋째 자리에서 `HALF_UP`으로 반올림합니다.
     */
    fun get(
        currency: String,
        paidDate: LocalDate,
    ): ReferenceExchangeRateResult {
        if (paidDate.isAfter(clock.instant().atOffset(LATEST_OFFSET).toLocalDate())) {
            throw BusinessException(CommonErrorCode.INVALID_REQUEST)
        }

        val provider = referenceRateProviderPort.provider
        val stored = referenceExchangeRateRepository.findLatest(provider, currency, paidDate.minusDays(MAX_FALLBACK_DAYS), paidDate)
        meterRegistry.counter(LOOKUP_METRIC, "provider", provider, "result", if (stored != null) "hit" else "miss").increment()
        if (stored == null) {
            log.info { "event=reference_rate_not_found provider=$provider currency=$currency paidDate=$paidDate" }
            throw BusinessException(ExchangeRateErrorCode.NOT_PUBLISHED)
        }
        return result(currency, stored.rate, provider, stored.baseDate)
    }

    private fun result(
        currency: String,
        rate: BigDecimal,
        provider: String,
        baseDate: LocalDate,
    ) = ReferenceExchangeRateResult(currency, rate.setScale(2, RoundingMode.HALF_UP), provider, baseDate)

    companion object {
        private val log = KotlinLogging.logger {}
        private const val LOOKUP_METRIC = "exchange.rate.reference.lookup"
        private const val MAX_FALLBACK_DAYS = 7L
        private val LATEST_OFFSET = ZoneOffset.ofHours(14)
    }
}
