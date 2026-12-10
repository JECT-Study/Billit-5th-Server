package com.ject.module.member.domain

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
import java.time.LocalDate
import java.util.UUID

@Entity
@Table(name = "withdrawal_reason")
class WithdrawalReason(
    /** 한 번의 탈퇴에서 고른 사유 행을 묶는 무작위 UUID입니다. 회원을 알아낼 수 없게 회원 ID나 탈퇴 시각에서 만들지 않습니다. */
    @field:Column(name = "withdrawal_id", nullable = false, updatable = false)
    val withdrawalId: UUID,
    @field:Enumerated(EnumType.STRING)
    @field:JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @field:Column(name = "reason", nullable = false)
    val reason: WithdrawalReasonType,
    @field:Column(name = "other_reason_text", nullable = true)
    val otherReasonText: String?,
    /** 탈퇴 날짜(한국 시간)입니다. 시각까지 남기면 `member.withdrawn_at`과 맞춰 회원을 알아낼 수 있어 날짜로만 저장합니다. */
    @field:Column(name = "withdrawn_on", nullable = false, updatable = false)
    val withdrawnOn: LocalDate,
) {
    /** 무작위 UUID입니다. 일련번호는 같은 날 탈퇴한 회원의 순서와 맞춰 회원을 알아낼 수 있어 쓰지 않습니다. */
    @field:Id
    @field:GeneratedValue(strategy = GenerationType.UUID)
    @field:Column(name = "id")
    var id: UUID? = null
        protected set
}
