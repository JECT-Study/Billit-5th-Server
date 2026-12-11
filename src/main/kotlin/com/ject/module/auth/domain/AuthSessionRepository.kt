package com.ject.module.auth.domain

import java.time.Instant
import java.util.UUID

interface AuthSessionRepository {
    fun save(authSession: AuthSession): AuthSession

    fun findById(id: UUID): AuthSession?

    /**
     * 세션의 버전이 [expectedVersion]이고 종료되지 않았을 때만 Refresh Token을 회전합니다.
     *
     * 현재 해시를 직전 해시로 옮기고 새 해시, 만료 시각과 회전 시각을 기록한 뒤 버전을 올립니다. 그 사이 다른 회전이나 종료가 반영됐으면 변경하지 않고 `false`를 반환합니다.
     * 자체 트랜잭션에서 실행합니다.
     */
    fun rotateRefreshToken(
        id: UUID,
        expectedVersion: Long,
        newRefreshTokenHash: String,
        newRefreshTokenExpiresAt: Instant,
        rotatedAt: Instant,
    ): Boolean

    /**
     * 종료되지 않은 세션을 [revokedAt]에 종료하고 버전을 올립니다. 이미 종료됐거나 세션이 없으면 `false`를 반환합니다.
     *
     * 버전과 관계없이 종료하므로 동시에 진행 중인 회전보다 우선합니다. 호출하는 트랜잭션이 있으면 참여하고, 없으면 자체 트랜잭션에서 실행합니다.
     */
    fun revokeIfActive(
        id: UUID,
        revokedAt: Instant,
    ): Boolean

    /**
     * [memberId]의 종료되지 않은 세션 [id]의 행을 잠그고 `true`를 반환합니다. 세션이 없거나 종료됐거나 다른 회원의 세션이면 `false`입니다.
     *
     * 세션 종료([revokeIfActive])와 같은 세션의 다른 잠금은 트랜잭션이 끝날 때까지 기다리며, 잠금을 기다리는 동안 커밋된 세션 종료도 반영합니다.
     * 세션에 딸린 데이터를 세션 종료와 어긋나지 않게 바꿀 때 씁니다.
     *
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션이 필요하며, 잠금은 그 트랜잭션이 끝날 때 풀립니다.
     */
    fun lockIfActive(
        id: UUID,
        memberId: Long,
    ): Boolean

    /**
     * 회원의 로그인 세션 행을 세션 ID 순서로 모두 잠급니다. 회원 탈퇴가 세션에 딸린 푸시 토큰을 지우기 전에 부릅니다.
     *
     * 로그아웃과 푸시 토큰 등록은 세션 행을 먼저 잠근 뒤 푸시 토큰을 바꾸므로, 탈퇴도 같은 순서로 잠가야 교착 상태가 생기지 않습니다.
     *
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션이 필요하며, 잠금은 그 트랜잭션이 끝날 때 풀립니다.
     */
    fun lockByMemberId(memberId: Long)

    /** [ids] 중 종료되지 않았고 Refresh Token이 [now]에 만료되지 않은 세션의 ID를 반환합니다. 로그아웃된 기기에 푸시를 보내지 않을 때 씁니다. */
    fun findActiveIds(
        ids: Collection<UUID>,
        now: Instant,
    ): Set<UUID>

    /**
     * 회원의 로그인 세션을 모두 지웁니다. 회원 탈퇴에서 이후 요청을 401로 거절하도록 씁니다.
     *
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다. DB 오류는 그대로 던집니다.
     */
    fun deleteByMemberId(memberId: Long)
}
