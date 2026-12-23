package com.ject.module.auth.infra.persistence

import com.ject.module.auth.domain.AuthSession
import com.ject.module.auth.domain.AuthSessionRepository
import com.ject.module.auth.infra.persistence.jpa.AuthSessionJpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

@Repository
class AuthSessionRepositoryAdapter(
    private val authSessionJpaRepository: AuthSessionJpaRepository,
) : AuthSessionRepository {
    override fun save(authSession: AuthSession): AuthSession = authSessionJpaRepository.save(authSession)

    override fun findById(id: UUID): AuthSession? = authSessionJpaRepository.findByIdOrNull(id)

    override fun rotateRefreshToken(
        id: UUID,
        expectedVersion: Long,
        newRefreshTokenHash: String,
        newRefreshTokenExpiresAt: Instant,
        rotatedAt: Instant,
    ): Boolean =
        authSessionJpaRepository.rotateRefreshToken(
            id = id,
            expectedVersion = expectedVersion,
            newRefreshTokenHash = newRefreshTokenHash,
            newRefreshTokenExpiresAt = newRefreshTokenExpiresAt,
            rotatedAt = rotatedAt,
        ) == 1

    override fun revokeIfActive(
        id: UUID,
        revokedAt: Instant,
    ): Boolean = authSessionJpaRepository.revokeIfActive(id, revokedAt) == 1

    override fun lockIfActive(
        id: UUID,
        memberId: Long,
    ): Boolean = authSessionJpaRepository.lockIfActive(id, memberId) != null

    override fun findActiveIds(
        ids: Collection<UUID>,
        now: Instant,
    ): Set<UUID> = if (ids.isEmpty()) emptySet() else authSessionJpaRepository.findActiveIds(ids, now).toSet()

    override fun lockByMemberId(memberId: Long) {
        authSessionJpaRepository.lockByMemberId(memberId)
    }

    override fun deleteByMemberId(memberId: Long) {
        authSessionJpaRepository.deleteByMemberId(memberId)
    }
}
