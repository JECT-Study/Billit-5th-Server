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
import java.time.LocalDate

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

    override fun saveIfRateDiffersFromDefault(
        manualExchangeRate: ManualExchangeRate,
        now: Instant,
    ): Boolean =
        manualExchangeRateJpaRepository.insertIfRateDiffersFromDefault(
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
        exchangeDate: LocalDate?,
        page: Int,
        size: Int,
    ): List<ManualExchangeRate> {
        val pageable = PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")))
        return when {
            currency == null && exchangeDate == null -> {
                manualExchangeRateJpaRepository.findByTripIdAndCreatedByTripMemberId(tripId, createdByTripMemberId, pageable)
            }

            currency != null && exchangeDate == null -> {
                manualExchangeRateJpaRepository.findByTripIdAndCreatedByTripMemberIdAndCurrency(
                    tripId,
                    createdByTripMemberId,
                    currency.name,
                    pageable,
                )
            }

            currency == null -> {
                manualExchangeRateJpaRepository.findByTripIdAndCreatedByTripMemberIdAndExchangeDate(
                    tripId,
                    createdByTripMemberId,
                    checkNotNull(exchangeDate),
                    pageable,
                )
            }

            else -> {
                manualExchangeRateJpaRepository.findByTripIdAndCreatedByTripMemberIdAndCurrencyAndExchangeDate(
                    tripId,
                    createdByTripMemberId,
                    currency.name,
                    checkNotNull(exchangeDate),
                    pageable,
                )
            }
        }
    }

    override fun countRecords(
        tripId: Long,
        createdByTripMemberId: Long,
        currency: ExchangeCurrency?,
        exchangeDate: LocalDate?,
    ): Long =
        when {
            currency == null && exchangeDate == null -> {
                manualExchangeRateJpaRepository.countByTripIdAndCreatedByTripMemberId(tripId, createdByTripMemberId)
            }

            currency != null && exchangeDate == null -> {
                manualExchangeRateJpaRepository.countByTripIdAndCreatedByTripMemberIdAndCurrency(
                    tripId,
                    createdByTripMemberId,
                    currency.name,
                )
            }

            currency == null -> {
                manualExchangeRateJpaRepository.countByTripIdAndCreatedByTripMemberIdAndExchangeDate(
                    tripId,
                    createdByTripMemberId,
                    checkNotNull(exchangeDate),
                )
            }

            else -> {
                manualExchangeRateJpaRepository.countByTripIdAndCreatedByTripMemberIdAndCurrencyAndExchangeDate(
                    tripId,
                    createdByTripMemberId,
                    currency.name,
                    checkNotNull(exchangeDate),
                )
            }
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
