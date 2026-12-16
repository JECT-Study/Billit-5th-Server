package com.ject.module.exchangerate.infra.persistence

import com.ject.module.exchangerate.domain.ReferenceExchangeRate
import com.ject.module.exchangerate.domain.ReferenceExchangeRateRepository
import com.ject.module.exchangerate.infra.persistence.jpa.ReferenceExchangeRateJpaRepository
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

@Repository
class ReferenceExchangeRateRepositoryAdapter(
    private val referenceExchangeRateJpaRepository: ReferenceExchangeRateJpaRepository,
) : ReferenceExchangeRateRepository {
    override fun findLatest(
        provider: String,
        currency: String,
        from: LocalDate,
        to: LocalDate,
    ): ReferenceExchangeRate? =
        referenceExchangeRateJpaRepository.findFirstByProviderAndCurrencyAndBaseDateBetweenOrderByBaseDateDesc(provider, currency, from, to)

    override fun saveIfAbsent(
        provider: String,
        currency: String,
        baseDate: LocalDate,
        rate: BigDecimal,
        createdAt: Instant,
    ): Boolean = referenceExchangeRateJpaRepository.insertIfAbsent(provider, currency, baseDate, rate, createdAt) == 1
}
