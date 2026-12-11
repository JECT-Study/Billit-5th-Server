package com.ject.module.expense.domain

import com.ject.global.persistence.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/**
 * 회원이 `임시저장`으로 남긴 지출 입력값입니다. 지출이 아니므로 지출 목록, 누적액과 정산에 넣지 않습니다.
 *
 * 금액은 결제 통화가 없을 수 있어 지출처럼 최소 단위의 정수로 바꾸지 않고 입력값 그대로 저장합니다.
 * 부담자와 품목은 앱이 다시 채울 입력값으로만 쓰므로 별도 테이블 없이 JSONB 배열로 저장합니다.
 * 수정은 조건부 UPDATE 한 번으로 하므로 이 Entity는 생성에만 씁니다. [updatedAt]이 API의 `savedAt`입니다.
 */
@Entity
@Table(name = "expense_draft")
class ExpenseDraft(
    @field:Column(name = "trip_id", nullable = false)
    val tripId: Long,
    @field:Column(name = "created_by_trip_member_id", nullable = false)
    val createdByTripMemberId: Long,
    @field:Column(name = "idempotency_key", nullable = false)
    val idempotencyKey: UUID,
    @field:Column(name = "name", nullable = false)
    val name: String,
    @field:Enumerated(EnumType.STRING)
    @field:JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @field:Column(name = "split_type", nullable = false)
    val splitType: SplitType,
    @field:Enumerated(EnumType.STRING)
    @field:JdbcTypeCode(SqlTypes.CHAR)
    @field:Column(name = "currency", nullable = true)
    val currency: ExpenseCurrency?,
    @field:Column(name = "paid_date", nullable = true)
    val paidDate: LocalDate?,
    @field:Enumerated(EnumType.STRING)
    @field:JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @field:Column(name = "payment_method", nullable = true)
    val paymentMethod: PaymentMethod?,
    @field:Column(name = "payer_trip_member_id", nullable = true)
    val payerTripMemberId: Long?,
    @field:Column(name = "amount", nullable = true)
    val amount: BigDecimal?,
    @field:Column(name = "discount_amount", nullable = true)
    val discountAmount: BigDecimal?,
    @field:Column(name = "exchange_rate", nullable = true)
    val exchangeRate: BigDecimal?,
    @field:Enumerated(EnumType.STRING)
    @field:JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @field:Column(name = "exchange_rate_source", nullable = true)
    val exchangeRateSource: RateSource?,
    @field:Column(name = "exchange_rate_provider", nullable = true)
    val exchangeRateProvider: String?,
    @field:Column(name = "exchange_rate_base_date", nullable = true)
    val exchangeRateBaseDate: LocalDate?,
    @field:JdbcTypeCode(SqlTypes.JSON)
    @field:Column(name = "trip_member_ids", nullable = false)
    val tripMemberIds: List<Long>,
    @field:JdbcTypeCode(SqlTypes.JSON)
    @field:Column(name = "items", nullable = false)
    val items: List<ExpenseDraftItem>,
) : BaseEntity() {
    @field:Id
    @field:GeneratedValue(strategy = GenerationType.IDENTITY)
    @field:Column(name = "id")
    var id: Long? = null
        protected set

    companion object {
        /** [command]의 입력값으로 [createdByTripMemberId]가 [tripId]에 저장하는 새 지출 임시저장본을 만듭니다. */
        fun create(
            tripId: Long,
            createdByTripMemberId: Long,
            idempotencyKey: UUID,
            command: SaveExpenseDraftCommand,
        ): ExpenseDraft =
            ExpenseDraft(
                tripId = tripId,
                createdByTripMemberId = createdByTripMemberId,
                idempotencyKey = idempotencyKey,
                name = command.name,
                splitType = command.splitType,
                currency = command.currency,
                paidDate = command.paidDate,
                paymentMethod = command.paymentMethod,
                payerTripMemberId = command.payerTripMemberId,
                amount = command.amount,
                discountAmount = command.discountAmount,
                exchangeRate = command.exchangeRate,
                exchangeRateSource = command.exchangeRateSource,
                exchangeRateProvider = command.exchangeRateProvider,
                exchangeRateBaseDate = command.exchangeRateBaseDate,
                tripMemberIds = command.tripMemberIds,
                items = command.items,
            )
    }
}
