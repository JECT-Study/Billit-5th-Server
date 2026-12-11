package com.ject.module.notification.infra.persistence.jpa

import com.ject.module.notification.domain.PushDevice
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface PushDeviceJpaRepository : JpaRepository<PushDevice, Long> {
    /**
     * 종료되지 않은 회원의 로그인 세션 행을 `FOR NO KEY UPDATE`로 잠그고 1을 반환합니다. 조건에 맞는 세션이 없으면 `null`입니다.
     *
     * 로그아웃의 세션 종료와 같은 세션의 다른 등록은 이 잠금을 기다리며, 먼저 커밋된 세션 종료는 잠금을 얻은 뒤 다시 읽어 반영합니다.
     */
    @Query(
        nativeQuery = true,
        value = """
        SELECT 1
        FROM auth_session s
        WHERE s.id = :authSessionId
          AND s.member_id = :memberId
          AND s.revoked_at IS NULL
        FOR NO KEY UPDATE
        """,
    )
    fun lockActiveSession(
        @Param("authSessionId") authSessionId: UUID,
        @Param("memberId") memberId: Long,
    ): Int?

    @Modifying
    @Query("DELETE FROM PushDevice d WHERE d.authSessionId = :authSessionId AND d.pushToken <> :pushToken")
    fun deleteOtherTokensOfSession(
        @Param("authSessionId") authSessionId: UUID,
        @Param("pushToken") pushToken: String,
    ): Int

    /** 토큰이 다른 세션에 있으면 그 행을 이 세션으로 옮기고, 없으면 새로 넣습니다. 같은 토큰의 동시 등록은 늦은 쪽이 앞선 행을 옮깁니다. */
    @Modifying
    @Query(
        nativeQuery = true,
        value = """
        INSERT INTO push_device (auth_session_id, member_id, push_token, created_at, updated_at)
        VALUES (:authSessionId, :memberId, :pushToken, :registeredAt, :registeredAt)
        ON CONFLICT ON CONSTRAINT uq_push_device_push_token
        DO UPDATE SET auth_session_id = EXCLUDED.auth_session_id,
                      member_id = EXCLUDED.member_id,
                      updated_at = EXCLUDED.updated_at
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
    @Query("DELETE FROM PushDevice d WHERE d.memberId = :memberId")
    fun deleteByMemberId(
        @Param("memberId") memberId: Long,
    ): Int
}
