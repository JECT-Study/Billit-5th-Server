package com.ject.module.exchangerate.infra.persistence

import com.ject.global.error.BusinessException
import com.ject.global.persistence.violatedUniqueConstraint
import com.ject.module.exchangerate.domain.ExchangeCurrency
import com.ject.module.exchangerate.domain.ExchangeRateErrorCode
import com.ject.module.exchangerate.domain.ManualExchangeRate
import com.ject.module.exchangerate.domain.ManualExchangeRateRepository
import com.ject.module.exchangerate.infra.persistence.jdsl.ManualExchangeRateJdslRepository
import com.ject.module.exchangerate.infra.persistence.jpa.ManualExchangeRateJpaRepository
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate

@Repository
class ManualExchangeRateRepositoryAdapter(
    private val manualExchangeRateJpaRepository: ManualExchangeRateJpaRepository,
    private val manualExchangeRateJdslRepository: ManualExchangeRateJdslRepository,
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
    ): List<ManualExchangeRate> =
        manualExchangeRateJdslRepository.findRecords(
            tripId = tripId,
            createdByTripMemberId = createdByTripMemberId,
            currency = currency?.name,
            exchangeDate = exchangeDate,
            offset = page * size,
            limit = size,
        )

    override fun countRecords(
        tripId: Long,
        createdByTripMemberId: Long,
        currency: ExchangeCurrency?,
        exchangeDate: LocalDate?,
    ): Long = manualExchangeRateJdslRepository.countRecords(tripId, createdByTripMemberId, currency?.name, exchangeDate)

    override fun deleteRecord(
        id: Long,
        tripId: Long,
        createdByTripMemberId: Long,
    ): Boolean = manualExchangeRateJpaRepository.deleteRecord(id, tripId, createdByTripMemberId) > 0

    companion object {
        private const val RECORD_UNIQUE_CONSTRAINT = "uq_manual_exchange_rate_record"
    }

    override fun deleteRecordsByCreators(createdByTripMemberIds: Collection<Long>): Int {
        if (createdByTripMemberIds.isEmpty()) {
            return 0
        }
        return manualExchangeRateJpaRepository.deleteRecordsByCreators(createdByTripMemberIds)
    }

    override fun deleteExpiredWithdrawnAdminTripRecords(cutoff: Instant): Int =
        manualExchangeRateJpaRepository.deleteExpiredWithdrawnAdminTripRecords(TripMemberRole.ADMIN, TripMemberStatus.WITHDRAWN, cutoff)
}
