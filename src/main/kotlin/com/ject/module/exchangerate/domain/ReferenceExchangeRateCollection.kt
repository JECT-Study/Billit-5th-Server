package com.ject.module.exchangerate.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.time.LocalDate

/**
 * 날짜마다 한 행으로 두는 기준 환율 수집 기록입니다. [completedAt]이 `null`이면 수집을 마치지 않은 날짜입니다.
 *
 * 행은 [ReferenceExchangeRateCollectionRepository]의 조건부 쿼리로만 저장하고 바꾸며, JPA로 저장하지 않습니다.
 */
@Entity
@Table(name = "reference_exchange_rate_collection")
class ReferenceExchangeRateCollection(
    @field:Column(name = "provider", nullable = false)
    val provider: String,
    @field:Column(name = "rate_date", nullable = false)
    val rateDate: LocalDate,
    @field:Column(name = "lease_expires_at", nullable = false)
    val leaseExpiresAt: Instant,
    @field:Column(name = "completed_at")
    val completedAt: Instant?,
    @field:Column(name = "created_at", nullable = false)
    val createdAt: Instant,
) {
    @field:Id
    @field:GeneratedValue(strategy = GenerationType.IDENTITY)
    @field:Column(name = "id")
    var id: Long? = null
        protected set
}
