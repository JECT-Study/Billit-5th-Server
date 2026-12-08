package com.ject.module.settlement.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 포함 지출 스냅샷의 참여자별 부담액입니다. 확정할 때 [SettlementExpense]와 함께 복사하며 바꾸지 않습니다. */
@Entity
@Table(name = "settlement_expense_share")
class SettlementExpenseShare(
    @field:Column(name = "settlement_expense_id", nullable = false)
    val settlementExpenseId: Long,
    @field:Column(name = "trip_member_id", nullable = false)
    val tripMemberId: Long,
    @field:Column(name = "amount", nullable = false)
    val amount: Long,
    @field:Column(name = "krw_amount", nullable = false)
    val krwAmount: Long,
) {
    @field:Id
    @field:GeneratedValue(strategy = GenerationType.IDENTITY)
    @field:Column(name = "id")
    var id: Long? = null
        protected set
}
