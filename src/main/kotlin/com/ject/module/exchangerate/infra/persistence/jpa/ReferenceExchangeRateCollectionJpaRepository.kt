package com.ject.module.exchangerate.infra.persistence.jpa

import com.ject.module.exchangerate.domain.ReferenceExchangeRateCollection
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate

interface ReferenceExchangeRateCollectionJpaRepository : JpaRepository<ReferenceExchangeRateCollection, Long> {
    @Query(
        """
        SELECT c.rateDate FROM ReferenceExchangeRateCollection c
        WHERE c.provider = :provider AND c.rateDate BETWEEN :from AND :to AND c.completedAt IS NOT NULL
        """,
    )
    fun findCompletedRateDates(
        @Param("provider") provider: String,
        @Param("from") from: LocalDate,
        @Param("to") to: LocalDate,
    ): List<LocalDate>

    /** 외부 조회를 사이에 둔 흐름에서 쓰므로 UseCase가 아니라 이 단일 쿼리가 트랜잭션을 엽니다. */
    @Transactional
    @Modifying
    @Query(
        """
        INSERT INTO reference_exchange_rate_collection (provider, rate_date, lease_expires_at, completed_at, created_at)
        VALUES (:provider, :rateDate, :leaseExpiresAt, NULL, :now)
        ON CONFLICT (provider, rate_date) DO UPDATE
        SET lease_expires_at = EXCLUDED.lease_expires_at
        WHERE reference_exchange_rate_collection.completed_at IS NULL
          AND reference_exchange_rate_collection.lease_expires_at <= :now
        """,
        nativeQuery = true,
    )
    fun insertOrTakeOverLease(
        @Param("provider") provider: String,
        @Param("rateDate") rateDate: LocalDate,
        @Param("leaseExpiresAt") leaseExpiresAt: Instant,
        @Param("now") now: Instant,
    ): Int

    @Transactional
    @Modifying
    @Query(
        """
        UPDATE reference_exchange_rate_collection
        SET completed_at = :now
        WHERE provider = :provider AND rate_date = :rateDate AND completed_at IS NULL
        """,
        nativeQuery = true,
    )
    fun markCompleted(
        @Param("provider") provider: String,
        @Param("rateDate") rateDate: LocalDate,
        @Param("now") now: Instant,
    ): Int
}
