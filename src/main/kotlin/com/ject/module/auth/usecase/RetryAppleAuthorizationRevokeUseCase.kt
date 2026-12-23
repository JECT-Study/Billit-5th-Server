package com.ject.module.auth.usecase

import com.ject.module.auth.domain.AppleRefreshTokenRepository
import com.ject.module.auth.implement.AppleAuthorizationRevoker
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service

/**
 * 탈퇴한 회원의 애플 Refresh Token이 남아 있으면 애플 연결 해제를 다시 요청합니다.
 *
 * 애플 호출이 DB 트랜잭션을 붙잡지 않도록 트랜잭션 없이 회원마다 [AppleAuthorizationRevoker]를 호출합니다.
 * 한 회원이 실패해도 WARN 로그를 남기고 다음 회원을 처리하며, 실패한 회원의 토큰은 다음 실행에서 다시 시도합니다.
 */
@Service
class RetryAppleAuthorizationRevokeUseCase(
    private val appleRefreshTokenRepository: AppleRefreshTokenRepository,
    private val appleAuthorizationRevoker: AppleAuthorizationRevoker,
) {
    fun retry() {
        val memberIds = appleRefreshTokenRepository.findWithdrawnMemberIds()
        var failedCount = 0
        memberIds.forEach { memberId ->
            try {
                appleAuthorizationRevoker.revoke(memberId)
            } catch (exception: Exception) {
                failedCount++
                log.warn(exception) { "event=apple_authorization_revoke_retry_failed memberId=$memberId" }
            }
        }
        log.info { "event=apple_authorization_revoke_retried targetCount=${memberIds.size} failedCount=$failedCount" }
    }

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
