package com.ject.module.exchangerate.infra.persistence.jpa

import com.ject.module.exchangerate.domain.ManualExchangeRate
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

interface ManualExchangeRateJpaRepository : JpaRepository<ManualExchangeRate, Long> {
    fun findByTripIdAndCreatedByTripMemberId(
        tripId: Long,
        createdByTripMemberId: Long,
        pageable: Pageable,
    ): List<ManualExchangeRate>

    fun findByTripIdAndCreatedByTripMemberIdAndCurrency(
        tripId: Long,
        createdByTripMemberId: Long,
        currency: String,
        pageable: Pageable,
    ): List<ManualExchangeRate>

    /**
     * 가장 최근 기록의 환율이 [rate]와 같지 않을 때만 저장하는 INSERT 한 번입니다. 가장 최근 기록이 없으면 서브쿼리가 NULL이므로 저장합니다.
     * 지출을 저장하는 트랜잭션에 참여해야 하므로 `@Transactional`을 붙이지 않습니다.
     */
    @Modifying
    @Query(
        """
        INSERT INTO manual_exchange_rate (
            trip_id, currency, rate, exchange_date, exchange_method, created_by_trip_member_id, created_at, updated_at
        )
        SELECT :tripId, :currency, :rate, :exchangeDate, CAST(:exchangeMethod AS exchange_method), :createdByTripMemberId, :now, :now
        WHERE (
            SELECT latest.rate
            FROM manual_exchange_rate latest
            WHERE latest.trip_id = :tripId
              AND latest.created_by_trip_member_id = :createdByTripMemberId
              AND latest.currency = :currency
            ORDER BY latest.created_at DESC, latest.id DESC
            LIMIT 1
        ) IS DISTINCT FROM :rate
        ON CONFLICT ON CONSTRAINT uq_manual_exchange_rate_record DO NOTHING
        """,
        nativeQuery = true,
    )
    fun insertIfRateDiffersFromLatest(
        @Param("tripId") tripId: Long,
        @Param("createdByTripMemberId") createdByTripMemberId: Long,
        @Param("currency") currency: String,
        @Param("rate") rate: BigDecimal,
        @Param("exchangeDate") exchangeDate: LocalDate,
        @Param("exchangeMethod") exchangeMethod: String,
        @Param("now") now: Instant,
    ): Int

    fun countByTripIdAndCreatedByTripMemberId(
        tripId: Long,
        createdByTripMemberId: Long,
    ): Long

    fun countByTripIdAndCreatedByTripMemberIdAndCurrency(
        tripId: Long,
        createdByTripMemberId: Long,
        currency: String,
    ): Long

    @Transactional
    @Modifying
    @Query(
        """
        DELETE FROM ManualExchangeRate r
        WHERE r.id = :id AND r.tripId = :tripId AND r.createdByTripMemberId = :createdByTripMemberId
        """,
    )
    fun deleteRecord(
        @Param("id") id: Long,
        @Param("tripId") tripId: Long,
        @Param("createdByTripMemberId") createdByTripMemberId: Long,
    ): Int
}
