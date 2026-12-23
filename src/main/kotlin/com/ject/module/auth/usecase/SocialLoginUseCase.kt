package com.ject.module.auth.usecase

import com.ject.global.error.BusinessException
import com.ject.module.auth.domain.AppleRefreshTokenRepository
import com.ject.module.auth.domain.AuthErrorCode
import com.ject.module.auth.domain.SocialIdentity
import com.ject.module.auth.domain.SocialLoginResult
import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.module.auth.usecase.port.AppleAuthorizationPort
import com.ject.module.auth.usecase.port.SocialIdTokenPort
import com.ject.module.member.domain.AuthProvider
import com.ject.module.member.domain.MemberRepository
import com.ject.module.member.domain.MemberStatus
import com.ject.module.member.domain.SocialMemberResult
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/**
 * 소셜 계정으로 로그인하거나 가입 절차를 시작합니다. 구글과 카카오는 ID 토큰, 애플은 ID 토큰과 인가 코드로 인증합니다.
 *
 * 제공자 호출(JWKS 조회, 애플 인가 코드 교환)이 DB 트랜잭션을 붙잡지 않도록 외부 호출을 모두 마친 뒤 DB에 씁니다.
 * 이후 쓰기는 회원 생성, 가입 전용 토큰 발급 시각 기록, 애플 Refresh Token 저장, 세션 생성이며 각 저장이 자체 트랜잭션으로 커밋됩니다. 세션 생성은 로그인 기록과 함께 한 트랜잭션으로 커밋합니다.
 * 이 UseCase는 여러 쓰기를 하나로 묶는 트랜잭션을 열지 않습니다. 중간에 실패해도 먼저 저장한 값은 다음 로그인에서 재사용하거나 교체되므로 로그인 결과에 영향을 주지 않습니다.
 *
 * 가입 중 회원에게는 가입 전용 토큰 발급 시각을 회원 행에 먼저 기록한 뒤 같은 시각으로 토큰을 발급합니다.
 * 가입을 마치지 않은 회원의 주기 삭제(DB 함수 `delete_expired_pending_members`)는 이 시각이 오래된 행만 지우므로, 발급한 가입 전용 토큰이 유효한 동안에는 그 회원 행이 지워지지 않습니다.
 */
@Service
class SocialLoginUseCase(
    private val socialIdTokenPort: SocialIdTokenPort,
    private val appleAuthorizationPort: AppleAuthorizationPort,
    private val memberRepository: MemberRepository,
    private val appleRefreshTokenRepository: AppleRefreshTokenRepository,
    private val authTokenCreator: AuthTokenCreator,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    /** 구글과 카카오 ID 토큰으로 로그인합니다. */
    fun login(
        provider: AuthProvider,
        idToken: String,
    ): SocialLoginResult {
        require(provider != AuthProvider.APPLE) { "애플 로그인은 인가 코드가 필요합니다." }
        val identity = socialIdTokenPort.verify(provider, idToken)
        val now = clock.instant()

        val member = findOrCreateMember(provider, identity, now)

        rejectWithdrawnMember(member)
        return issueLoginResult(member, now)
    }

    /**
     * 애플 ID 토큰과 인가 코드로 로그인합니다.
     *
     * 1. ID 토큰을 먼저 검증해, 유효하지 않으면 인가 코드를 쓰지 않고 401로 실패합니다.
     * 2. 인가 코드를 교환합니다. 인가 코드는 한 번만 교환할 수 있어 응답을 받지 못해 같은 코드로 재시도하면 401이며, 앱은 소셜 인증을 다시 진행합니다.
     * 3. 교환 응답의 ID 토큰이 다른 사용자이면 401로 실패하고 회원을 만들지 않습니다.
     * 4. 교환으로 받은 애플 Refresh Token을 탈퇴 시 연결 해제용으로 암호화해 저장합니다. 이미 있으면 교체합니다.
     *    가입 중 회원은 가입 전용 토큰 발급 시각을 기록한 뒤에 저장하므로, 저장하는 동안 주기 삭제가 그 회원 행을 지우지 않습니다.
     */
    fun loginWithApple(
        idToken: String,
        authorizationCode: String,
    ): SocialLoginResult {
        val identity = socialIdTokenPort.verify(AuthProvider.APPLE, idToken)
        val authorization = appleAuthorizationPort.exchangeAuthorizationCode(authorizationCode)
        if (authorization.subject != identity.subject) {
            log.warn { "event=apple_authorization_subject_mismatch" }
            throw BusinessException(AuthErrorCode.SOCIAL_AUTHENTICATION_FAILED)
        }

        val now = clock.instant()

        val member = findOrCreateMember(AuthProvider.APPLE, identity, now)

        rejectWithdrawnMember(member)
        if (authorization.refreshToken == null) {
            log.warn { "event=apple_refresh_token_missing memberId=${member.memberId}" }
        } else {
            appleRefreshTokenRepository.save(member.memberId, authorization.refreshToken)
        }
        return issueLoginResult(member, now)
    }

    /** 탈퇴하면 외부 사용자 ID를 지우므로 여기 오는 회원은 탈퇴 처리가 끝나지 않은 경우입니다. 재가입 정책이 정해지기 전까지 로그인을 거절합니다. */
    private fun rejectWithdrawnMember(member: SocialMemberResult) {
        if (member.status == MemberStatus.WITHDRAWN) {
            throw BusinessException(AuthErrorCode.SOCIAL_AUTHENTICATION_FAILED)
        }
    }

    /** 가입 중 회원의 가입 전용 토큰은 [findOrCreateMember]가 회원 행에 기록한 발급 시각 [now]로 발급합니다. */
    private fun issueLoginResult(
        member: SocialMemberResult,
        now: Instant,
    ): SocialLoginResult =
        when (member.status) {
            MemberStatus.ACTIVE -> {
                // 세션과 로그인 기록을 한 트랜잭션으로 커밋합니다. 외부 제공자 호출은 이미 끝났습니다.
                val tokens = checkNotNull(transactionTemplate.execute { authTokenCreator.createMemberTokens(member.memberId) })
                SocialLoginResult.Authenticated(tokens)
            }

            MemberStatus.PENDING -> {
                SocialLoginResult.RegistrationRequired(authTokenCreator.createRegistrationToken(member.memberId, issuedAt = now))
            }

            MemberStatus.WITHDRAWN -> {
                throw BusinessException(AuthErrorCode.SOCIAL_AUTHENTICATION_FAILED)
            }
        }

    /**
     * 소셜 계정의 회원을 찾고, 없으면 가입 중 회원으로 만듭니다. 가입 중 회원에는 가입 전용 토큰 발급 시각 [now]를 기록합니다.
     *
     * 조회한 뒤 다른 요청이나 주기 삭제가 회원을 바꿨으면 다시 조회합니다.
     * - 같은 소셜 계정의 최초 로그인이 동시에 들어오면 유니크 제약으로 한 건만 저장되고, 나머지는 저장된 회원을 다시 조회합니다.
     * - 조회한 가입 중 회원이 주기 삭제로 지워졌으면 발급 시각을 기록하지 못하므로 다시 조회해 새 가입 중 회원을 만듭니다.
     * - 조회한 가입 중 회원이 그 사이 가입을 완료했으면 다시 조회해 가입 완료 회원으로 로그인합니다.
     */
    private fun findOrCreateMember(
        provider: AuthProvider,
        identity: SocialIdentity,
        now: Instant,
    ): SocialMemberResult {
        for (attempt in 1..MEMBER_LOOKUP_ATTEMPTS) {
            val member = memberRepository.findBySocialAccount(provider, identity.subject)
            when (member?.status) {
                null -> {
                    val memberId = memberRepository.createPendingMember(provider, identity.subject, registrationTokenIssuedAt = now)
                    if (memberId != null) {
                        return SocialMemberResult(memberId = memberId, status = MemberStatus.PENDING)
                    }
                }

                MemberStatus.PENDING -> {
                    if (memberRepository.recordRegistrationTokenIssuedIfPending(member.memberId, issuedAt = now)) {
                        return member
                    }
                }

                MemberStatus.ACTIVE,
                MemberStatus.WITHDRAWN,
                -> {
                    return member
                }
            }
        }
        error("소셜 계정의 회원이 조회할 때마다 바뀌어 로그인할 회원을 정하지 못했습니다.")
    }

    companion object {
        /**
         * 회원을 다시 조회하는 횟수의 상한입니다. 다시 조회할 때마다 다른 요청이나 주기 삭제가 회원을 한 번 바꾼 것이며,
         * 가장 긴 경우가 삭제된 가입 중 회원 조회, 동시 생성에 밀린 저장, 그 사이 가입 완료, 가입 완료 회원 조회의 네 번입니다.
         */
        private const val MEMBER_LOOKUP_ATTEMPTS = 4
        private val log = KotlinLogging.logger {}
    }
}
