package com.ject.module.notification.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.auth.domain.AuthSessionRepository
import com.ject.module.member.domain.MemberRepository
import com.ject.module.notification.domain.PushDeviceRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * 현재 로그인 세션에 기기의 Expo 푸시 토큰을 등록합니다. 같은 세션이 다시 등록하면 토큰을 바꿉니다.
 *
 * 같은 토큰을 다른 세션이 가지고 있으면 그 행을 이 세션으로 옮깁니다. 한 기기에서 계정을 바꿔 로그인하면 이전 계정의 푸시가 그 기기로 가지 않습니다.
 */
@Service
class RegisterPushTokenUseCase(
    private val memberRepository: MemberRepository,
    private val authSessionRepository: AuthSessionRepository,
    private val pushDeviceRepository: PushDeviceRepository,
    private val clock: Clock,
) {
    /**
     * 1. 회원 행을 공유 잠금으로 잠급니다. 탈퇴했으면 401 `COMMON_UNAUTHORIZED`입니다.
     *    탈퇴도 회원 행을 먼저 잠그므로, 탈퇴가 토큰을 지운 뒤 세션을 지우기 전에 새 토큰이 끼어들지 못합니다.
     * 2. 세션 행을 잠근 뒤 토큰을 저장합니다. 세션이 없거나 종료됐거나 다른 회원의 세션이면 아무것도 저장하지 않고 401입니다.
     *    로그아웃도 세션 행을 바꾸므로, 로그아웃이 먼저 커밋되면 등록은 종료된 세션으로 보고 거절합니다.
     */
    @Transactional
    fun register(
        memberId: Long,
        authSessionId: UUID,
        pushToken: String,
    ) {
        if (!memberRepository.lockIfNotWithdrawn(memberId)) {
            throw BusinessException(CommonErrorCode.UNAUTHORIZED)
        }
        if (!authSessionRepository.lockIfActive(authSessionId, memberId)) {
            throw BusinessException(CommonErrorCode.UNAUTHORIZED)
        }
        pushDeviceRepository.register(authSessionId, memberId, pushToken, clock.instant())
    }
}
