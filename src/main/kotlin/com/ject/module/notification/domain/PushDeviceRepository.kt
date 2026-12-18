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
     * 회원의 모든 기기 토큰과, 그 토큰으로 보내 영수증을 기다리는 티켓을 지웁니다. 회원 탈퇴에서 로그인 세션을 지우기 전에 호출합니다.
     * DB 오류는 그대로 던집니다.
     *
     * - 호출 전 검증: 회원 행을 먼저 잠가, 탈퇴 중에 새 토큰이 등록되지 않게 합니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다.
     */
    fun deleteByMemberId(memberId: Long)

    /**
     * 회원의 모든 기기 토큰을 지웁니다. 알림 설정이 모두 꺼졌을 때 호출합니다. 영수증을 기다리는 티켓은 지우지 않아 발송 결과를 계속 확인합니다.
     * 토큰이 없으면 아무것도 하지 않습니다. DB 오류는 그대로 던집니다.
     *
     * - 호출 전 검증: 회원 행을 먼저 잠가, 토큰 등록과 순서를 맞춥니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다. 설정 변경과 함께 커밋되거나 함께 롤백됩니다.
     */
    fun deleteDevicesByMemberId(memberId: Long)

    /** 회원들이 등록한 토큰을 모두 반환합니다. 세션이 종료됐거나 만료됐는지는 보지 않습니다. */
    fun findByMemberIds(memberIds: Collection<Long>): List<PushDeviceToken>

    /**
     * Expo가 더는 쓸 수 없다고 응답한 [pushToken]을 지웁니다. [sentAt] 뒤에 다른 세션으로 옮겨 온 토큰은 새로 등록된 토큰이므로 지우지 않습니다.
     * 토큰이 없으면 아무것도 하지 않습니다. DB 오류는 그대로 던집니다.
     *
     * - 트랜잭션: 호출하는 쪽의 트랜잭션이 필요합니다.
     */
    fun deleteUnregistered(
        pushToken: String,
        sentAt: Instant,
    )
}
