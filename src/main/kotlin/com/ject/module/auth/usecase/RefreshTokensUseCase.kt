package com.ject.module.auth.usecase

import com.ject.global.error.BusinessException
import com.ject.module.auth.domain.AuthErrorCode
import com.ject.module.auth.domain.AuthSession
import com.ject.module.auth.domain.AuthSessionRepository
import com.ject.module.auth.domain.AuthTokenResult
import com.ject.module.auth.domain.LoginHistoryType
import com.ject.module.auth.domain.RefreshTokenRetryPolicy
import com.ject.module.auth.domain.RefreshTokenSession
import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.module.auth.implement.LoginHistoryCreator
import com.ject.module.auth.implement.RefreshTokenHasher
import com.ject.module.auth.implement.RefreshTokenReader
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/**
 * Refresh Token을 회전해 같은 세션의 새 Access Token과 Refresh Token을 발급합니다.
 *
 * - 현재 Refresh Token이면 새 토큰 쌍을 발급하고 기존 토큰을 직전 토큰으로 옮깁니다.
 * - 직전 Refresh Token이 회전 후 재시도 허용 시간([RefreshTokenRetryPolicy]) 안에 다시 오면 응답을 받지 못한 재시도로 보고 한 번 더 회전합니다.
 *   이때 처음 토큰은 직전 토큰 자리에서 밀려나므로 같은 토큰의 두 번째 재시도는 재사용으로 처리됩니다.
 * - 그 밖의 이미 회전된 토큰은 재사용으로 보고 세션을 종료합니다. 같은 세션의 Access Token도 함께 401이 됩니다.
 *
 * 회전하면 접속 IP 주소를 로그인 기록에 남깁니다. 로그인을 로그아웃할 때까지 유지하므로 갱신 기록으로 이후 접속 주소를 추적합니다.
 *
 * 회전은 조건부 UPDATE 한 번과 기록 저장을 이 UseCase가 연 한 트랜잭션으로, 종료는 조건부 UPDATE 한 번을 자체 트랜잭션으로 커밋합니다. 재사용으로 세션을 종료한 뒤 401로 응답해야 하므로 UseCase 전체를 트랜잭션으로 묶지 않습니다.
 * 동시에 들어온 갱신은 세션 버전 조건으로 한 건만 회전하고 나머지는 401로 거절합니다. 거절된 요청은 재시도로 구분하지 않으므로,
 * 클라이언트는 한 세션의 갱신 요청을 한 번에 하나만 보내고 응답을 받은 뒤 다음 요청을 보내야 합니다.
 */
@Service
class RefreshTokensUseCase(
    private val refreshTokenReader: RefreshTokenReader,
    private val authSessionRepository: AuthSessionRepository,
    private val refreshTokenHasher: RefreshTokenHasher,
    private val authTokenCreator: AuthTokenCreator,
    private val refreshTokenRetryPolicy: RefreshTokenRetryPolicy,
    private val loginHistoryCreator: LoginHistoryCreator,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    fun refresh(refreshToken: String): AuthTokenResult {
        val tokenSession = refreshTokenReader.read(refreshToken) ?: throw invalidRefreshToken()
        val session = authSessionRepository.findById(tokenSession.sessionId)
        if (session == null || session.revokedAt != null || session.memberId != tokenSession.memberId) {
            val reason =
                when {
                    session == null -> "SESSION_NOT_FOUND"
                    session.revokedAt != null -> "SESSION_REVOKED"
                    else -> "MEMBER_MISMATCH"
                }
            logRejected(tokenSession, reason)
            throw invalidRefreshToken()
        }

        val now = clock.instant()
        val tokenHash = refreshTokenHasher.hash(refreshToken)
        val isCurrentToken = refreshTokenHasher.matches(tokenHash, session.refreshTokenHash)
        if (isCurrentToken && !now.isBefore(session.refreshTokenExpiresAt)) {
            logRejected(tokenSession, "EXPIRED")
            throw invalidRefreshToken()
        }
        if (!isCurrentToken && !isRetryWithPreviousToken(session, tokenHash, now)) {
            val revoked = authSessionRepository.revokeIfActive(session.id, now)
            log.warn { "event=refresh_token_reuse_detected sessionId=${session.id} revoked=$revoked" }
            throw invalidRefreshToken()
        }

        val tokens = authTokenCreator.createSessionTokens(session.memberId, session.id, now)
        val rotated =
            checkNotNull(
                transactionTemplate.execute {
                    // 회전과 갱신 기록을 한 트랜잭션으로 커밋해, 기록 저장이 실패하면 회전도 되돌립니다.
                    val isRotated =
                        authSessionRepository.rotateRefreshToken(
                            id = session.id,
                            expectedVersion = checkNotNull(session.version),
                            newRefreshTokenHash = refreshTokenHasher.hash(tokens.refreshToken),
                            newRefreshTokenExpiresAt = now.plus(AuthTokenCreator.REFRESH_TOKEN_TTL),
                            rotatedAt = now,
                        )
                    if (isRotated) {
                        loginHistoryCreator.create(session.memberId, LoginHistoryType.TOKEN_REFRESH, now)
                    }
                    isRotated
                },
            )
        if (!rotated) {
            // 조회 후 다른 갱신이나 로그아웃이 먼저 반영됐습니다. 재사용 공격으로 단정할 수 없어 세션은 그대로 둡니다.
            logRejected(tokenSession, "CONCURRENT_UPDATE")
            throw invalidRefreshToken()
        }
        return tokens
    }

    private fun isRetryWithPreviousToken(
        session: AuthSession,
        tokenHash: String,
        now: Instant,
    ): Boolean {
        val previousHash = session.previousRefreshTokenHash
        val rotatedAt = session.refreshTokenRotatedAt
        if (previousHash == null || rotatedAt == null) {
            return false
        }
        return refreshTokenHasher.matches(tokenHash, previousHash) && refreshTokenRetryPolicy.isWithinGracePeriod(rotatedAt, now)
    }

    private fun logRejected(
        session: RefreshTokenSession,
        reason: String,
    ) {
        log.info { "event=refresh_token_rejected reason=$reason sessionId=${session.sessionId} memberId=${session.memberId}" }
    }

    private fun invalidRefreshToken() = BusinessException(AuthErrorCode.REFRESH_TOKEN_INVALID)

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
