package com.ject.module.exchangerate.infra.persistence

import com.ject.module.exchangerate.domain.ReferenceExchangeRateCollectionRepository
import com.ject.module.exchangerate.infra.persistence.jpa.ReferenceExchangeRateCollectionJpaRepository
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate

@Repository
class ReferenceExchangeRateCollectionRepositoryAdapter(
    private val referenceExchangeRateCollectionJpaRepository: ReferenceExchangeRateCollectionJpaRepository,
) : ReferenceExchangeRateCollectionRepository {
    override fun findCompletedRateDates(
        provider: String,
        from: LocalDate,
        to: LocalDate,
    ): Set<LocalDate> = referenceExchangeRateCollectionJpaRepository.findCompletedRateDates(provider, from, to).toSet()

    override fun acquireLease(
        provider: String,
        rateDate: LocalDate,
        leaseExpiresAt: Instant,
        now: Instant,
    ): Boolean = referenceExchangeRateCollectionJpaRepository.insertOrTakeOverLease(provider, rateDate, leaseExpiresAt, now) == 1

    override fun complete(
        provider: String,
        rateDate: LocalDate,
        now: Instant,
    ): Boolean = referenceExchangeRateCollectionJpaRepository.markCompleted(provider, rateDate, now) == 1
}
