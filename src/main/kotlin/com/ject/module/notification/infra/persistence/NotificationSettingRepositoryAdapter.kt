package com.ject.module.notification.infra.persistence

import com.ject.module.notification.domain.NotificationSetting
import com.ject.module.notification.domain.NotificationSettingRepository
import com.ject.module.notification.domain.NotificationSettings
import com.ject.module.notification.infra.persistence.jpa.NotificationSettingJpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class NotificationSettingRepositoryAdapter(
    private val notificationSettingJpaRepository: NotificationSettingJpaRepository,
) : NotificationSettingRepository {
    override fun find(memberId: Long): NotificationSettings =
        notificationSettingJpaRepository.findByIdOrNull(memberId)?.toSettings() ?: NotificationSettings.DEFAULT

    override fun findAll(memberIds: Collection<Long>): Map<Long, NotificationSettings> {
        val saved = notificationSettingJpaRepository.findAllById(memberIds).associate { it.memberId to it.toSettings() }
        return memberIds.associateWith { saved[it] ?: NotificationSettings.DEFAULT }
    }

    override fun update(
        memberId: Long,
        settlementPushEnabled: Boolean?,
        receivedPushEnabled: Boolean?,
        expensePushEnabled: Boolean?,
        updatedAt: Instant,
    ): NotificationSettings {
        notificationSettingJpaRepository.upsert(memberId, settlementPushEnabled, receivedPushEnabled, expensePushEnabled, updatedAt)
        return checkNotNull(notificationSettingJpaRepository.findByIdOrNull(memberId)).toSettings()
    }

    override fun deleteByMemberId(memberId: Long) {
        notificationSettingJpaRepository.deleteByMemberId(memberId)
    }

    private fun NotificationSetting.toSettings(): NotificationSettings =
        NotificationSettings(
            settlementPushEnabled = settlementPushEnabled,
            receivedPushEnabled = receivedPushEnabled,
            expensePushEnabled = expensePushEnabled,
        )
}
