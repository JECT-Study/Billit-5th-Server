package com.ject.module.notification.infra.persistence.jpa

import com.ject.module.notification.domain.NotificationSetting
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface NotificationSettingJpaRepository : JpaRepository<NotificationSetting, Long> {
    /** `null`인 파라미터는 기존 값을 유지하고, 행이 없으면 켜진 값으로 채웁니다. */
    @Modifying(clearAutomatically = true)
    @Query(
        nativeQuery = true,
        value = """
        INSERT INTO notification_setting (
            member_id, is_settlement_push_enabled, is_received_push_enabled, is_expense_push_enabled, updated_at
        )
        VALUES (
            :memberId,
            COALESCE(CAST(:settlement AS BOOLEAN), TRUE),
            COALESCE(CAST(:received AS BOOLEAN), TRUE),
            COALESCE(CAST(:expense AS BOOLEAN), TRUE),
            :updatedAt
        )
        ON CONFLICT ON CONSTRAINT pk_notification_setting DO UPDATE SET
            is_settlement_push_enabled = COALESCE(CAST(:settlement AS BOOLEAN), notification_setting.is_settlement_push_enabled),
            is_received_push_enabled = COALESCE(CAST(:received AS BOOLEAN), notification_setting.is_received_push_enabled),
            is_expense_push_enabled = COALESCE(CAST(:expense AS BOOLEAN), notification_setting.is_expense_push_enabled),
            updated_at = EXCLUDED.updated_at
        """,
    )
    fun upsert(
        @Param("memberId") memberId: Long,
        @Param("settlement") settlementPushEnabled: Boolean?,
        @Param("received") receivedPushEnabled: Boolean?,
        @Param("expense") expensePushEnabled: Boolean?,
        @Param("updatedAt") updatedAt: Instant,
    ): Int

    @Modifying
    @Query("DELETE FROM NotificationSetting s WHERE s.memberId = :memberId")
    fun deleteByMemberId(
        @Param("memberId") memberId: Long,
    ): Int
}
