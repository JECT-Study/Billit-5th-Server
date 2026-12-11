package com.ject.module.notification.infra.persistence

import com.ject.module.notification.domain.PushDeviceRepository
import com.ject.module.notification.infra.persistence.jpa.PushDeviceJpaRepository
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

@Repository
class PushDeviceRepositoryAdapter(
    private val pushDeviceJpaRepository: PushDeviceJpaRepository,
) : PushDeviceRepository {
    override fun registerToActiveSession(
        authSessionId: UUID,
        memberId: Long,
        pushToken: String,
        registeredAt: Instant,
    ): Boolean {
        pushDeviceJpaRepository.lockActiveSession(authSessionId, memberId) ?: return false
        // 세션의 기존 토큰을 먼저 지워야, 토큰을 옮겨 오는 UPSERT가 세션 UNIQUE 제약과 부딪히지 않습니다.
        pushDeviceJpaRepository.deleteOtherTokensOfSession(authSessionId, pushToken)
        pushDeviceJpaRepository.upsertByPushToken(authSessionId, memberId, pushToken, registeredAt)
        return true
    }

    override fun deleteByAuthSessionId(authSessionId: UUID) {
        pushDeviceJpaRepository.deleteByAuthSessionId(authSessionId)
    }

    override fun deleteByMemberId(memberId: Long) {
        pushDeviceJpaRepository.deleteByMemberId(memberId)
    }
}
