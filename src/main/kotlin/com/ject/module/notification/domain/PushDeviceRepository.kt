package com.ject.module.notification.domain

import java.time.Instant
import java.util.UUID

interface PushDeviceRepository {
    /**
     * 종료되지 않은 로그인 세션 [authSessionId]에 [pushToken]을 등록합니다. 세션에 다른 토큰이 있으면 새 토큰으로 바꿉니다.
     *
     * 같은 토큰이 다른 세션에 있으면 그 행을 이 세션으로 옮겨, 기기를 넘겨받은 계정에만 푸시가 가게 합니다.
     * 먼저 세션 행을 잠그므로 같은 세션의 등록과 로그아웃은 차례로 처리되고, 잠금을 기다리는 동안 커밋된 세션 종료도 반영합니다.
     * 세션이 없거나 종료됐거나 [memberId]의 세션이 아니면 아무것도 바꾸지 않고 `false`를 반환합니다. DB 오류는 그대로 던집니다.
     *
     * - 호출 전 검증: 회원 탈퇴와 순서를 맞추도록 회원 행을 먼저 잠가야 합니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션이 필요하며, 세션 잠금은 그 트랜잭션이 끝날 때 풀립니다.
     */
    fun registerToActiveSession(
        authSessionId: UUID,
        memberId: Long,
        pushToken: String,
        registeredAt: Instant,
    ): Boolean

    /**
     * 로그인 세션 [authSessionId]의 토큰을 지웁니다. 로그아웃한 기기에 푸시가 가지 않게 합니다. 토큰이 없으면 아무것도 하지 않습니다. DB 오류는 그대로 던집니다.
     *
     * - 호출 전 검증: 세션 종료를 같은 트랜잭션에서 먼저 반영합니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다. 세션 종료와 함께 커밋되거나 함께 롤백됩니다.
     */
    fun deleteByAuthSessionId(authSessionId: UUID)

    /**
     * 회원의 모든 기기 토큰을 지웁니다. 회원 탈퇴에서 로그인 세션을 지우기 전에 호출합니다. DB 오류는 그대로 던집니다.
     *
     * - 호출 전 검증: 회원 행을 먼저 잠가, 탈퇴 중에 새 토큰이 등록되지 않게 합니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다.
     */
    fun deleteByMemberId(memberId: Long)
}
