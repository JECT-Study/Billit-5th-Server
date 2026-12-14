package com.ject.module.auth.infra.persistence.jpa

import com.ject.module.auth.domain.AuthSession
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

interface AuthSessionJpaRepository : JpaRepository<AuthSession, UUID> {
    @Modifying
    @Query(
        """
        UPDATE AuthSession s
        SET s.previousRefreshTokenHash = s.refreshTokenHash,
            s.refreshTokenHash = :newRefreshTokenHash,
            s.refreshTokenExpiresAt = :newRefreshTokenExpiresAt,
            s.refreshTokenRotatedAt = :rotatedAt,
            s.updatedAt = :rotatedAt,
            s.version = s.version + 1
        WHERE s.id = :id
          AND s.version = :expectedVersion
          AND s.revokedAt IS NULL
        """,
    )
    fun rotateRefreshToken(
        @Param("id") id: UUID,
        @Param("expectedVersion") expectedVersion: Long,
        @Param("newRefreshTokenHash") newRefreshTokenHash: String,
        @Param("newRefreshTokenExpiresAt") newRefreshTokenExpiresAt: Instant,
        @Param("rotatedAt") rotatedAt: Instant,
    ): Int

    @Transactional
    @Modifying
    @Query(
        """
        UPDATE AuthSession s
        SET s.revokedAt = :revokedAt,
            s.updatedAt = :revokedAt,
            s.version = s.version + 1
        WHERE s.id = :id
          AND s.revokedAt IS NULL
        """,
    )
    fun revokeIfActive(
        @Param("id") id: UUID,
        @Param("revokedAt") revokedAt: Instant,
    ): Int

    @Query(
        nativeQuery = true,
        value = """
        SELECT 1
        FROM auth_session s
        WHERE s.id = :id
          AND s.member_id = :memberId
          AND s.revoked_at IS NULL
        FOR NO KEY UPDATE
        """,
    )
    fun lockIfActive(
        @Param("id") id: UUID,
        @Param("memberId") memberId: Long,
    ): Int?

    @Query(
        nativeQuery = true,
        value = "SELECT CAST(s.id AS VARCHAR) FROM auth_session s WHERE s.member_id = :memberId ORDER BY s.id FOR UPDATE",
    )
    fun lockByMemberId(
        @Param("memberId") memberId: Long,
    ): List<String>

    @Query("SELECT s.id FROM AuthSession s WHERE s.id IN :ids AND s.revokedAt IS NULL AND s.refreshTokenExpiresAt > :now")
    fun findActiveIds(
        @Param("ids") ids: Collection<UUID>,
        @Param("now") now: Instant,
    ): List<UUID>

    @Modifying
    @Query("DELETE FROM AuthSession s WHERE s.memberId = :memberId")
    fun deleteByMemberId(
        @Param("memberId") memberId: Long,
    ): Int
}
