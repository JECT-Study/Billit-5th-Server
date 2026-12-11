package com.ject.module.notification.infra.persistence

import com.ject.module.notification.domain.PushTicket
import com.ject.module.notification.domain.PushTicketRepository
import com.ject.module.notification.infra.persistence.jpa.PushTicketJpaRepository
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class PushTicketRepositoryAdapter(
    private val pushTicketJpaRepository: PushTicketJpaRepository,
) : PushTicketRepository {
    override fun saveAll(tickets: List<PushTicket>) {
        tickets.forEach { pushTicketJpaRepository.insert(it.id, it.pushToken, it.createdAt) }
    }

    override fun findCreatedBefore(
        before: Instant,
        afterId: String?,
        limit: Int,
    ): List<PushTicket> = pushTicketJpaRepository.findCreatedBefore(before, afterId, limit)

    override fun deleteByIds(ids: Collection<String>) {
        if (ids.isNotEmpty()) {
            pushTicketJpaRepository.deleteByIds(ids)
        }
    }

    override fun deleteCreatedBefore(before: Instant): Int = pushTicketJpaRepository.deleteCreatedBefore(before)
}
