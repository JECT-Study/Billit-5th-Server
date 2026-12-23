package com.ject.module.notification.domain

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
import java.time.Duration
import java.time.Instant

/**
 * 회원의 알림함에 남는 알림 하나입니다. 문구는 저장하지 않고 조회할 때 [NotificationMessage]로 만듭니다.
 *
 * 종류별로 채우는 값은 DB CHECK 제약이 보장합니다. 지출 등록만 [expenseId]를, 정산 요청, 정산 취소와 받았어요만 [settlementId]를 가지며,
 * 받았어요와 지출 등록만 문구의 `○○`인 [actorTripMemberId]를 가집니다. 마케팅 수신 동의는 여행과 관계없으므로 [tripId]도 없습니다.
 */
@Entity
@Table(name = "notification")
class Notification(
    @field:Column(name = "member_id", nullable = false)
    val memberId: Long,
    @field:Enumerated(EnumType.STRING)
    @field:JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @field:Column(name = "type", nullable = false)
    val type: NotificationType,
    @field:Column(name = "trip_id", nullable = true)
    val tripId: Long?,
    @field:Column(name = "actor_trip_member_id", nullable = true)
    val actorTripMemberId: Long?,
    @field:Column(name = "settlement_id", nullable = true)
    val settlementId: Long?,
    @field:Column(name = "expense_id", nullable = true)
    val expenseId: Long?,
    @field:Column(name = "created_at", nullable = false)
    val createdAt: Instant,
) {
    @field:Id
    @field:GeneratedValue(strategy = GenerationType.IDENTITY)
    @field:Column(name = "id")
    var id: Long? = null
        protected set

    /** 회원이 알림을 읽은 시각입니다. `null`이면 읽지 않은 알림입니다. 읽음 처리는 [NotificationRepository]가 조건부 UPDATE로 합니다. */
    @field:Column(name = "read_at", nullable = true)
    var readAt: Instant? = null
        protected set

    companion object {
        /** 알림함에 알림을 남기는 기간입니다. 지나면 조회에서 빼고 삭제 배치가 지웁니다. */
        val RETENTION: Duration = Duration.ofDays(30)
    }
}
