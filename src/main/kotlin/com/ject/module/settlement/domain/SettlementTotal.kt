package com.ject.module.settlement.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

/** 정산을 확정할 때 저장한 정산 통화별 총액입니다. 탈퇴 회원의 기록을 지워도 바꾸지 않습니다. */
@Entity
@Table(name = "settlement_total")
class SettlementTotal(
    @field:Column(name = "settlement_id", nullable = false)
    val settlementId: Long,
    @field:JdbcTypeCode(SqlTypes.CHAR)
    @field:Column(name = "currency", nullable = false)
    val currency: String,
    @field:Column(name = "amount", nullable = false)
    val amount: Long,
    @field:Column(name = "expense_count", nullable = false)
    val expenseCount: Int,
) {
    @field:Id
    @field:GeneratedValue(strategy = GenerationType.IDENTITY)
    @field:Column(name = "id")
    var id: Long? = null
        protected set
}
