package com.ject.module.settlement.domain

import com.ject.global.persistence.BaseEntity
import com.ject.module.expense.domain.PaymentMethod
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

/** 정산에 포함한 지출을 확정할 때의 값으로 복사한 스냅샷입니다. 저장한 뒤에는 바꾸지 않습니다. */
@Entity
@Table(name = "settlement_expense")
class SettlementExpense(
    @field:Column(name = "settlement_id", nullable = false)
    val settlementId: Long,
    @field:Column(name = "expense_id", nullable = false)
    val expenseId: Long,
    @field:Column(name = "trip_id", nullable = false)
    val tripId: Long,
    @field:Column(name = "name", nullable = false)
    val name: String,
    @field:Column(name = "paid_date", nullable = false)
    val paidDate: LocalDate,
    @field:Enumerated(EnumType.STRING)
    @field:JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @field:Column(name = "payment_method", nullable = false)
    val paymentMethod: PaymentMethod,
    @field:Column(name = "payer_trip_member_id", nullable = false)
    val payerTripMemberId: Long,
    @field:JdbcTypeCode(SqlTypes.CHAR)
    @field:Column(name = "currency", nullable = false)
    val currency: String,
    @field:Column(name = "amount", nullable = false)
    val amount: Long,
    @field:Column(name = "exchange_rate", nullable = false)
    val exchangeRate: BigDecimal,
    @field:Column(name = "krw_amount", nullable = false)
    val krwAmount: Long,
) : BaseEntity() {
    @field:Id
    @field:GeneratedValue(strategy = GenerationType.IDENTITY)
    @field:Column(name = "id")
    var id: Long? = null
        protected set
}
