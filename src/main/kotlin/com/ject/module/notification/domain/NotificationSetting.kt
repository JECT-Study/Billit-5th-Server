package com.ject.module.notification.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/**
 * 회원이 바꾼 알림 종류별 푸시 수신 설정입니다. 설정을 바꾼 적이 없는 회원은 행이 없으며 세 설정 모두 켜진 것으로 봅니다.
 *
 * 저장과 수정은 [NotificationSettingRepository]가 조건부 UPSERT로 처리하므로 이 Entity는 조회에만 씁니다.
 */
@Entity
@Table(name = "notification_setting")
class NotificationSetting(
    @field:Id
    @field:Column(name = "member_id")
    val memberId: Long,
    @field:Column(name = "is_settlement_push_enabled", nullable = false)
    val settlementPushEnabled: Boolean,
    @field:Column(name = "is_received_push_enabled", nullable = false)
    val receivedPushEnabled: Boolean,
    @field:Column(name = "is_expense_push_enabled", nullable = false)
    val expensePushEnabled: Boolean,
    @field:Column(name = "updated_at", nullable = false)
    val updatedAt: Instant,
)
