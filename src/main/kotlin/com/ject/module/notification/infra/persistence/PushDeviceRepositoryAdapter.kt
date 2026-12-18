package com.ject.module.notification.infra.persistence

import com.ject.module.notification.domain.PushDeviceRepository
import com.ject.module.notification.domain.PushDeviceToken
import com.ject.module.notification.infra.persistence.jpa.PushDeviceJpaRepository
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

@Repository
class PushDeviceRepositoryAdapter(
    private val pushDeviceJpaRepository: PushDeviceJpaRepository,
) : PushDeviceRepository {
    override fun register(
        authSessionId: UUID,
        memberId: Long,
        pushToken: String,
        registeredAt: Instant,
    ) {
        // 세션의 기존 토큰을 먼저 지워야, 토큰을 옮겨 오는 UPSERT가 세션 UNIQUE 제약과 부딪히지 않습니다.
        pushDeviceJpaRepository.deleteOtherTokensOfSession(authSessionId, pushToken)
        pushDeviceJpaRepository.upsertByPushToken(authSessionId, memberId, pushToken, registeredAt)
    }

    override fun deleteByAuthSessionId(authSessionId: UUID) {
        pushDeviceJpaRepository.deleteByAuthSessionId(authSessionId)
    }

    override fun deleteByMemberId(memberId: Long) {
        // 티켓은 토큰으로만 회원과 이어지므로 기기 행을 지우기 전에 지웁니다.
        pushDeviceJpaRepository.deleteTicketsByMemberId(memberId)
        pushDeviceJpaRepository.deleteByMemberId(memberId)
    }

    override fun deleteDevicesByMemberId(memberId: Long) {
        pushDeviceJpaRepository.deleteByMemberId(memberId)
    }

    override fun findByMemberIds(memberIds: Collection<Long>): List<PushDeviceToken> =
        if (memberIds.isEmpty()) {
            emptyList()
        } else {
            pushDeviceJpaRepository.findByMemberIdIn(memberIds).map { PushDeviceToken(it.authSessionId, it.memberId, it.pushToken) }
        }

    override fun deleteUnregistered(
        pushToken: String,
        sentAt: Instant,
    ) {
        pushDeviceJpaRepository.deleteUnregistered(pushToken, sentAt)
    }
}
