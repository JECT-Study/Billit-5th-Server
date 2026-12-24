package com.ject.module.settlement.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

/**
 * 정산을 확정할 때 저장한 참여자의 정산 통화별 결제액과 부담액입니다. 포함 지출의 결제자나 부담자이면 잔액이 0이어도 저장합니다.
 *
 * 다른 참여자가 탈퇴해도 바꾸지 않으며, 본인이 탈퇴하면 부담액 스냅샷과 함께 지웁니다.
 */
@Entity
@Table(name = "settlement_balance")
class SettlementBalance(
    @field:Column(name = "settlement_id", nullable = false)
    val settlementId: Long,
    @field:Column(name = "trip_member_id", nullable = false)
    val tripMemberId: Long,
    @field:JdbcTypeCode(SqlTypes.CHAR)
    @field:Column(name = "currency", nullable = false)
    val currency: String,
    @field:Column(name = "paid_amount", nullable = false)
    val paidAmount: Long,
    @field:Column(name = "share_amount", nullable = false)
    val shareAmount: Long,
) {
    @field:Id
    @field:GeneratedValue(strategy = GenerationType.IDENTITY)
    @field:Column(name = "id")
    var id: Long? = null
        protected set

    /** 양수는 받을 금액, 음수는 보낼 금액의 합계입니다. 송금 관계는 이 잔액을 나눈 것이므로 참여자의 송금 합계와 같습니다. */
    val balance: Long
        get() = paidAmount - shareAmount
}
