package com.ject.module.notification.infra.persistence

import com.ject.module.notification.domain.Notification
import com.ject.module.notification.domain.NotificationRepository
import com.ject.module.notification.infra.persistence.jpa.NotificationJpaRepository
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class NotificationRepositoryAdapter(
    private val notificationJpaRepository: NotificationJpaRepository,
) : NotificationRepository {
    override fun saveAll(notifications: List<Notification>) {
        notificationJpaRepository.saveAll(notifications)
    }

    override fun findReceived(
        memberId: Long,
        since: Instant,
        offset: Int,
        size: Int,
    ): List<Notification> = notificationJpaRepository.findReceived(memberId, since, offset, size)

    override fun countReceived(
        memberId: Long,
        since: Instant,
    ): Long = notificationJpaRepository.countReceived(memberId, since)

    override fun deleteCreatedBefore(cutoff: Instant): Int = notificationJpaRepository.deleteCreatedBefore(cutoff)

    override fun deleteByMemberId(memberId: Long) {
        notificationJpaRepository.deleteByMemberId(memberId)
    }

    override fun deleteByExpenseId(expenseId: Long) {
        notificationJpaRepository.deleteByExpenseId(expenseId)
    }
}
