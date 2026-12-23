package com.ject.module.notification.infra.persistence.jpa

import com.ject.module.notification.domain.PushDevice
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface PushDeviceJpaRepository : JpaRepository<PushDevice, Long> {
    @Modifying
    @Query("DELETE FROM PushDevice d WHERE d.authSessionId = :authSessionId AND d.pushToken <> :pushToken")
    fun deleteOtherTokensOfSession(
        @Param("authSessionId") authSessionId: UUID,
        @Param("pushToken") pushToken: String,
    ): Int

    /**
     * 토큰이 다른 세션에 있으면 그 행을 이 세션으로 옮기고, 없으면 새로 넣습니다. 같은 토큰의 동시 등록은 늦은 쪽이 앞선 행을 옮깁니다.
     * 옮길 때는 새 세션의 등록으로 보고 등록 시각을 새로 씁니다. 같은 세션이 같은 토큰을 다시 등록하면 바꾸지 않습니다.
     */
    @Modifying
    @Query(
        nativeQuery = true,
        value = """
        INSERT INTO push_device (auth_session_id, member_id, push_token, created_at, updated_at)
        VALUES (:authSessionId, :memberId, :pushToken, :registeredAt, :registeredAt)
        ON CONFLICT ON CONSTRAINT uq_push_device_push_token
        DO UPDATE SET auth_session_id = EXCLUDED.auth_session_id,
                      member_id = EXCLUDED.member_id,
                      created_at = EXCLUDED.created_at,
                      updated_at = EXCLUDED.updated_at
        WHERE push_device.auth_session_id <> EXCLUDED.auth_session_id
        """,
    )
    fun upsertByPushToken(
        @Param("authSessionId") authSessionId: UUID,
        @Param("memberId") memberId: Long,
        @Param("pushToken") pushToken: String,
        @Param("registeredAt") registeredAt: Instant,
    ): Int

    @Modifying
    @Query("DELETE FROM PushDevice d WHERE d.authSessionId = :authSessionId")
    fun deleteByAuthSessionId(
        @Param("authSessionId") authSessionId: UUID,
    ): Int

    @Modifying
    @Query(
        nativeQuery = true,
        value = "DELETE FROM push_ticket WHERE push_token IN (SELECT push_token FROM push_device WHERE member_id = :memberId)",
    )
    fun deleteTicketsByMemberId(
        @Param("memberId") memberId: Long,
    ): Int

    @Modifying
    @Query("DELETE FROM PushDevice d WHERE d.memberId = :memberId")
    fun deleteByMemberId(
        @Param("memberId") memberId: Long,
    ): Int

    fun findByMemberIdIn(memberIds: Collection<Long>): List<PushDevice>

    @Modifying
    @Query("DELETE FROM PushDevice d WHERE d.pushToken = :pushToken AND d.createdAt <= :sentAt")
    fun deleteUnregistered(
        @Param("pushToken") pushToken: String,
        @Param("sentAt") sentAt: Instant,
    ): Int
}
