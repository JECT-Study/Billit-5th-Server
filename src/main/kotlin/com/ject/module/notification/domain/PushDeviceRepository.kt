package com.ject.module.notification.domain

import java.time.Instant
import java.util.UUID

interface PushDeviceRepository {
    /**
     * 로그인 세션 [authSessionId]에 [pushToken]을 등록합니다. 세션에 다른 토큰이 있으면 새 토큰으로 바꿉니다.
     *
     * 같은 토큰이 다른 세션에 있으면 그 행을 이 세션으로 옮겨, 기기를 넘겨받은 계정에만 푸시가 가게 합니다. DB 오류는 그대로 던집니다.
     *
     * - 호출 전 검증: 회원 행, 세션 행 순서로 잠가 [memberId]의 종료되지 않은 세션인지 확인합니다. 탈퇴, 로그아웃과 순서를 맞추기 위해서입니다.
     * - 트랜잭션: 잠금과 같은 UseCase의 트랜잭션에 참여합니다.
     */
    fun register(
        authSessionId: UUID,
        memberId: Long,
        pushToken: String,
        registeredAt: Instant,
    )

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
