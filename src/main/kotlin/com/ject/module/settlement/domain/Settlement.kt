package com.ject.module.settlement.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.util.UUID

/** `created_at`을 발행 시각으로 쓰므로 저장할 때 생성 시각을 기록하는 `BaseEntity`를 상속하지 않습니다. */
@Entity
@Table(name = "settlement")
@EntityListeners(AuditingEntityListener::class)
class Settlement(
    @field:Column(name = "trip_id", nullable = false)
    val tripId: Long,
    @field:Enumerated(EnumType.STRING)
    @field:JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @field:Column(name = "settlement_method", nullable = true)
    val settlementMethod: SettlementMethod?,
    @field:JdbcTypeCode(SqlTypes.CHAR)
    @field:Column(name = "settlement_currency", nullable = true)
    val settlementCurrency: String?,
    @field:Enumerated(EnumType.STRING)
    @field:JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @field:Column(name = "status", nullable = false)
    val status: SettlementStatus,
    @field:Column(name = "preparation_lock_owner_trip_member_id", nullable = true)
    val preparationLockOwnerTripMemberId: Long?,
    @field:Column(name = "preparation_lock_token", nullable = true)
    val preparationLockToken: UUID?,
    @field:Column(name = "preparation_lock_expires_at", nullable = true)
    val preparationLockExpiresAt: Instant?,
) {
    @field:Id
    @field:GeneratedValue(strategy = GenerationType.IDENTITY)
    @field:Column(name = "id")
    var id: Long? = null
        protected set

    /** 정산 발행(확정) 시각입니다. 준비(`DRAFT`) 중에는 `null`입니다. */
    @field:Column(name = "created_at")
    var createdAt: Instant? = null
        protected set

    @field:LastModifiedDate
    @field:Column(name = "updated_at")
    var updatedAt: Instant? = null
        protected set

    @field:Column(name = "deleted_at")
    var deletedAt: Instant? = null
        protected set

    /** 발행 정산을 취소한 시각입니다. `CANCELED`가 아니면 `null`입니다. */
    @field:Column(name = "canceled_at")
    var canceledAt: Instant? = null
        protected set

    /** 탈퇴 회원의 정산서 스냅샷이나 송금 관계를 처음 삭제한 시각입니다. 삭제한 기록이 없으면 `null`입니다. */
    @field:Column(name = "records_deleted_at")
    var recordsDeletedAt: Instant? = null
        protected set

    fun isDeleted(): Boolean = deletedAt != null
}
