package com.ject.module.exchangerate.infra.persistence

import com.ject.global.error.BusinessException
import com.ject.global.persistence.violatedUniqueConstraint
import com.ject.module.exchangerate.domain.ExchangeCurrency
import com.ject.module.exchangerate.domain.ExchangeRateErrorCode
import com.ject.module.exchangerate.domain.ManualExchangeRate
import com.ject.module.exchangerate.domain.ManualExchangeRateRepository
import com.ject.module.exchangerate.infra.persistence.jpa.ManualExchangeRateJpaRepository
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class ManualExchangeRateRepositoryAdapter(
    private val manualExchangeRateJpaRepository: ManualExchangeRateJpaRepository,
) : ManualExchangeRateRepository {
    override fun save(manualExchangeRate: ManualExchangeRate): ManualExchangeRate =
        try {
            manualExchangeRateJpaRepository.saveAndFlush(manualExchangeRate)
        } catch (exception: DataIntegrityViolationException) {
            if (exception.violatedUniqueConstraint() != RECORD_UNIQUE_CONSTRAINT) {
                throw exception
            }
            throw BusinessException(ExchangeRateErrorCode.DUPLICATED, exception)
        }

    override fun saveIfRateDiffersFromLatest(
        manualExchangeRate: ManualExchangeRate,
        now: Instant,
    ): Boolean =
        manualExchangeRateJpaRepository.insertIfRateDiffersFromLatest(
            tripId = manualExchangeRate.tripId,
            createdByTripMemberId = manualExchangeRate.createdByTripMemberId,
            currency = manualExchangeRate.currency,
            rate = manualExchangeRate.rate,
            exchangeDate = manualExchangeRate.exchangeDate,
            exchangeMethod = manualExchangeRate.exchangeMethod.name,
            now = now,
        ) > 0

    override fun findRecords(
        tripId: Long,
        createdByTripMemberId: Long,
        currency: ExchangeCurrency?,
        page: Int,
        size: Int,
    ): List<ManualExchangeRate> {
        val pageable = PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")))
        return if (currency == null) {
            manualExchangeRateJpaRepository.findByTripIdAndCreatedByTripMemberId(tripId, createdByTripMemberId, pageable)
        } else {
            manualExchangeRateJpaRepository.findByTripIdAndCreatedByTripMemberIdAndCurrency(
                tripId,
                createdByTripMemberId,
                currency.name,
                pageable,
            )
        }
    }

    override fun countRecords(
        tripId: Long,
        createdByTripMemberId: Long,
        currency: ExchangeCurrency?,
    ): Long =
        if (currency == null) {
            manualExchangeRateJpaRepository.countByTripIdAndCreatedByTripMemberId(tripId, createdByTripMemberId)
        } else {
            manualExchangeRateJpaRepository.countByTripIdAndCreatedByTripMemberIdAndCurrency(tripId, createdByTripMemberId, currency.name)
        }

    override fun deleteRecord(
        id: Long,
        tripId: Long,
        createdByTripMemberId: Long,
    ): Boolean = manualExchangeRateJpaRepository.deleteRecord(id, tripId, createdByTripMemberId) > 0

    companion object {
        private const val RECORD_UNIQUE_CONSTRAINT = "uq_manual_exchange_rate_record"
    }
}
