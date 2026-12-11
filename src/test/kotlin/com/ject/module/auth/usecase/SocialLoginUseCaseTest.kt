package com.ject.module.auth.usecase

import com.ject.global.error.BusinessException
import com.ject.module.auth.domain.AppleAuthorizationResult
import com.ject.module.auth.domain.AuthErrorCode
import com.ject.module.auth.domain.SocialIdentity
import com.ject.module.auth.domain.SocialLoginResult
import com.ject.module.auth.usecase.port.AppleAuthorizationPort
import com.ject.module.auth.usecase.port.SocialIdTokenPort
import com.ject.module.member.domain.AuthProvider
import com.ject.module.member.domain.MemberRepository
import com.ject.support.IntegrationTestSupport
import com.nimbusds.jwt.SignedJWT
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.sql.DataSource

class SocialLoginUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var socialLoginUseCase: SocialLoginUseCase

    @MockitoBean
    private lateinit var socialIdTokenPort: SocialIdTokenPort

    @MockitoBean
    private lateinit var appleAuthorizationPort: AppleAuthorizationPort

    @MockitoSpyBean
    private lateinit var memberRepository: MemberRepository

    @Autowired
    private lateinit var dataSource: DataSource

    private val providerUserIds = mutableListOf<String>()

    init {
        afterEach {
            providerUserIds.forEach { providerUserId ->
                jdbc.update(
                    "DELETE FROM login_history WHERE member_id IN (SELECT id FROM member WHERE social_provider_user_id = ?)",
                    providerUserId,
                )
                jdbc.update(
                    "DELETE FROM auth_session WHERE member_id IN (SELECT id FROM member WHERE social_provider_user_id = ?)",
                    providerUserId,
                )
                jdbc.update(
                    "DELETE FROM apple_refresh_token WHERE member_id IN (SELECT id FROM member WHERE social_provider_user_id = ?)",
                    providerUserId,
                )
                jdbc.update("DELETE FROM member WHERE social_provider_user_id = ?", providerUserId)
            }
            providerUserIds.clear()
        }

        test("처음 로그인한 소셜 계정은 가입 중 회원을 만들고 세션 없이 가입 전용 토큰을 반환한다") {
            // given
            val providerUserId = givenVerifiedIdToken(AuthProvider.GOOGLE, "google-id-token")

            // when
            val result = socialLoginUseCase.login(AuthProvider.GOOGLE, "google-id-token")

            // then
            val registrationRequired = result.shouldBeInstanceOf<SocialLoginResult.RegistrationRequired>()
            val members = findMembers(AuthProvider.GOOGLE, providerUserId)
            assertSoftly {
                members.map { it["status"] } shouldBe listOf("PENDING")
                claims(registrationRequired.registrationToken) shouldBe
                    mapOf("sub" to members.single()["id"].toString(), "token_type" to "REGISTRATION")
                countSessions(members.single()["id"] as Long) shouldBe 0
            }
        }

        test("가입을 마치지 않은 회원이 다시 로그인하면 회원을 새로 만들지 않고 가입 전용 토큰을 반환한다") {
            // given
            val providerUserId = givenVerifiedIdToken(AuthProvider.KAKAO, "kakao-id-token")
            val memberId = insertMember(AuthProvider.KAKAO, providerUserId, "PENDING")

            // when
            val result = socialLoginUseCase.login(AuthProvider.KAKAO, "kakao-id-token")

            // then
            val registrationRequired = result.shouldBeInstanceOf<SocialLoginResult.RegistrationRequired>()
            assertSoftly {
                findMembers(AuthProvider.KAKAO, providerUserId).size shouldBe 1
                claims(registrationRequired.registrationToken)["sub"] shouldBe memberId.toString()
                countSessions(memberId) shouldBe 0
            }
        }

        test("가입을 마친 회원은 새 세션을 만들고 회원용 Access Token과 Refresh Token을 반환한다") {
            // given
            val providerUserId = givenVerifiedIdToken(AuthProvider.GOOGLE, "google-id-token")
            val memberId = insertMember(AuthProvider.GOOGLE, providerUserId, "ACTIVE")

            // when
            val result = socialLoginUseCase.login(AuthProvider.GOOGLE, "google-id-token")

            // then
            val authenticated = result.shouldBeInstanceOf<SocialLoginResult.Authenticated>()
            assertSoftly {
                claims(authenticated.tokens.accessToken) shouldBe mapOf("sub" to memberId.toString(), "token_type" to "ACCESS")
                claims(authenticated.tokens.refreshToken) shouldBe mapOf("sub" to memberId.toString(), "token_type" to "REFRESH")
                countSessions(memberId) shouldBe 1
            }
        }

        test("가입을 마친 회원의 로그인 기록 저장이 실패하면 세션도 만들지 않는다") {
            // given
            val providerUserId = givenVerifiedIdToken(AuthProvider.GOOGLE, "google-id-token")
            val memberId = insertMember(AuthProvider.GOOGLE, providerUserId, "ACTIVE")
            // 이 회원의 로그인 기록 저장만 DB가 거절하게 합니다.
            jdbc.execute("ALTER TABLE login_history ADD CONSTRAINT ck_login_history_test_reject CHECK (member_id <> $memberId) NOT VALID")

            // when
            try {
                shouldThrow<DataIntegrityViolationException> { socialLoginUseCase.login(AuthProvider.GOOGLE, "google-id-token") }
            } finally {
                jdbc.execute("ALTER TABLE login_history DROP CONSTRAINT ck_login_history_test_reject")
            }

            // then
            countSessions(memberId) shouldBe 0
        }

        test("같은 외부 사용자 ID라도 제공자가 다르면 다른 회원으로 처리한다") {
            // given
            val providerUserId = givenVerifiedIdToken(AuthProvider.KAKAO, "kakao-id-token")
            insertMember(AuthProvider.GOOGLE, providerUserId, "ACTIVE")

            // when
            val result = socialLoginUseCase.login(AuthProvider.KAKAO, "kakao-id-token")

            // then
            result.shouldBeInstanceOf<SocialLoginResult.RegistrationRequired>()
            findMembers(AuthProvider.KAKAO, providerUserId).map { it["status"] } shouldBe listOf("PENDING")
        }

        test("외부 사용자 ID가 남아 있는 탈퇴 회원은 401 AUTH_SOCIAL_AUTHENTICATION_FAILED로 거절하고 회원과 세션을 만들지 않는다") {
            // given
            val providerUserId = givenVerifiedIdToken(AuthProvider.GOOGLE, "google-id-token")
            val memberId = insertMember(AuthProvider.GOOGLE, providerUserId, "WITHDRAWN")

            // when
            val failure = shouldThrow<BusinessException> { socialLoginUseCase.login(AuthProvider.GOOGLE, "google-id-token") }

            // then
            assertSoftly {
                failure.errorCode shouldBe AuthErrorCode.SOCIAL_AUTHENTICATION_FAILED
                findMembers(AuthProvider.GOOGLE, providerUserId).size shouldBe 1
                countSessions(memberId) shouldBe 0
            }
        }

        test("ID 토큰 검증에 실패하면 회원을 조회하거나 만들지 않는다") {
            // given
            `when`(socialIdTokenPort.verify(AuthProvider.GOOGLE, "invalid-id-token"))
                .thenThrow(BusinessException(AuthErrorCode.SOCIAL_AUTHENTICATION_FAILED))

            // when
            val failure = shouldThrow<BusinessException> { socialLoginUseCase.login(AuthProvider.GOOGLE, "invalid-id-token") }

            // then
            failure.errorCode shouldBe AuthErrorCode.SOCIAL_AUTHENTICATION_FAILED
            verifyNoInteractions(memberRepository)
        }

        test("같은 소셜 계정의 최초 로그인이 동시에 들어와도 회원은 한 명만 만들고 두 요청 모두 그 회원의 가입 전용 토큰을 받는다") {
            // given
            val providerUserId = givenVerifiedIdToken(AuthProvider.GOOGLE, "google-id-token")
            // 두 요청이 모두 회원 없음을 확인한 뒤에 저장하도록 첫 조회 두 번을 맞춥니다.
            val barrier = CyclicBarrier(2)
            val firstLookups = AtomicInteger()
            doAnswer { invocation ->
                val result = invocation.callRealMethod()
                if (firstLookups.incrementAndGet() <= 2) {
                    barrier.await(10, TimeUnit.SECONDS)
                }
                result
            }.`when`(memberRepository).findBySocialAccount(AuthProvider.GOOGLE, providerUserId)
            val executor = Executors.newFixedThreadPool(2)

            // when
            val results =
                try {
                    List(2) { executor.submit<SocialLoginResult> { socialLoginUseCase.login(AuthProvider.GOOGLE, "google-id-token") } }
                        .map { it.get(30, TimeUnit.SECONDS) }
                } finally {
                    executor.shutdownNow()
                }

            // then
            val members = findMembers(AuthProvider.GOOGLE, providerUserId)
            val subjects =
                results.map { claims(it.shouldBeInstanceOf<SocialLoginResult.RegistrationRequired>().registrationToken)["sub"] }
            assertSoftly {
                members.size shouldBe 1
                subjects shouldBe List(2) { members.single()["id"].toString() }
            }
        }

        test("처음 로그인한 소셜 계정의 가입 중 회원에는 가입 전용 토큰의 발급 시각을 마지막 발급 시각으로 저장한다") {
            // given
            val providerUserId = givenVerifiedIdToken(AuthProvider.GOOGLE, "google-id-token")

            // when
            val result = socialLoginUseCase.login(AuthProvider.GOOGLE, "google-id-token")

            // then
            val registrationRequired = result.shouldBeInstanceOf<SocialLoginResult.RegistrationRequired>()
            val memberId = findMembers(AuthProvider.GOOGLE, providerUserId).single()["id"] as Long
            findRegistrationTokenIssuedAt(memberId).shouldBeIssueTimeOf(registrationRequired.registrationToken)
        }

        test("가입을 마치지 않은 회원이 다시 로그인하면 마지막 가입 전용 토큰 발급 시각을 새 토큰의 발급 시각으로 바꾼다") {
            // given
            val providerUserId = givenVerifiedIdToken(AuthProvider.KAKAO, "kakao-id-token")
            val memberId = insertMember(AuthProvider.KAKAO, providerUserId, "PENDING", issuedBefore = Duration.ofHours(23))
            val previousIssuedAt = checkNotNull(findRegistrationTokenIssuedAt(memberId))

            // when
            val result = socialLoginUseCase.login(AuthProvider.KAKAO, "kakao-id-token")

            // then
            val registrationRequired = result.shouldBeInstanceOf<SocialLoginResult.RegistrationRequired>()
            val storedIssuedAt = checkNotNull(findRegistrationTokenIssuedAt(memberId))
            assertSoftly {
                storedIssuedAt.isAfter(previousIssuedAt) shouldBe true
                storedIssuedAt.shouldBeIssueTimeOf(registrationRequired.registrationToken)
            }
        }

        test("조회한 가입 중 회원이 발급 시각을 기록하기 전에 가입을 완료했으면 회원용 토큰을 반환한다") {
            // given
            val providerUserId = givenVerifiedIdToken(AuthProvider.GOOGLE, "google-id-token")
            val memberId = insertMember(AuthProvider.GOOGLE, providerUserId, "PENDING")
            // 첫 조회가 가입 중 회원을 반환한 직후에 다른 요청이 가입을 완료한 상황을 만듭니다.
            val lookups = AtomicInteger()
            doAnswer { invocation ->
                val result = invocation.callRealMethod()
                if (lookups.incrementAndGet() == 1) {
                    jdbc.update("UPDATE member SET status = 'ACTIVE' WHERE id = ?", memberId)
                }
                result
            }.`when`(memberRepository).findBySocialAccount(AuthProvider.GOOGLE, providerUserId)

            // when
            val result = socialLoginUseCase.login(AuthProvider.GOOGLE, "google-id-token")

            // then
            val authenticated = result.shouldBeInstanceOf<SocialLoginResult.Authenticated>()
            assertSoftly {
                claims(authenticated.tokens.accessToken) shouldBe mapOf("sub" to memberId.toString(), "token_type" to "ACCESS")
                countSessions(memberId) shouldBe 1
            }
        }

        test("주기 삭제가 먼저 잠근 가입 중 회원으로 로그인하면 삭제가 끝난 뒤 새 가입 중 회원을 만들어 그 회원의 가입 전용 토큰을 반환한다") {
            // given
            val providerUserId = givenVerifiedIdToken(AuthProvider.KAKAO, "kakao-id-token")
            val expiredMemberId = insertMember(AuthProvider.KAKAO, providerUserId, "PENDING", issuedBefore = Duration.ofHours(25))
            val executor = Executors.newSingleThreadExecutor()

            // when
            val result =
                try {
                    dataSource.connection.use { connection ->
                        connection.autoCommit = false
                        // 주기 삭제가 회원 행을 지우고 아직 커밋하지 않은 상태입니다.
                        connection.createStatement().use { it.execute(DELETE_EXPIRED_PENDING_MEMBERS_SQL) }
                        val login = executor.submit(Callable { socialLoginUseCase.login(AuthProvider.KAKAO, "kakao-id-token") })
                        awaitLockWaiters(connection)
                        connection.commit()
                        login.get(20, TimeUnit.SECONDS)
                    }
                } finally {
                    executor.shutdownNow()
                }

            // then
            val registrationRequired = result.shouldBeInstanceOf<SocialLoginResult.RegistrationRequired>()
            val member = findMembers(AuthProvider.KAKAO, providerUserId).single()
            assertSoftly {
                (member["id"] != expiredMemberId) shouldBe true
                member["status"] shouldBe "PENDING"
                claims(registrationRequired.registrationToken)["sub"] shouldBe member["id"].toString()
            }
        }

        context("애플 로그인") {
            test("처음 로그인한 애플 계정은 가입 중 회원을 만들고 애플 Refresh Token을 암호화해 저장한다") {
                // given
                val providerUserId = givenVerifiedIdToken(AuthProvider.APPLE, "apple-id-token")
                givenExchangedAuthorizationCode("authorization-code", subject = providerUserId, refreshToken = "apple-refresh-token-1")

                // when
                val result = socialLoginUseCase.loginWithApple("apple-id-token", "authorization-code")

                // then
                val registrationRequired = result.shouldBeInstanceOf<SocialLoginResult.RegistrationRequired>()
                val member = findMembers(AuthProvider.APPLE, providerUserId).single()
                val memberId = member["id"] as Long
                val encrypted = findEncryptedAppleRefreshToken(memberId)
                assertSoftly {
                    member["status"] shouldBe "PENDING"
                    claims(registrationRequired.registrationToken)["sub"] shouldBe memberId.toString()
                    encrypted.contains("apple-refresh-token-1") shouldBe false
                    decryptAppleRefreshToken(encrypted, memberId) shouldBe "apple-refresh-token-1"
                }
            }

            test("가입을 마친 애플 회원이 다시 로그인하면 세션을 만들고 저장된 애플 Refresh Token을 새 토큰으로 교체한다") {
                // given
                val providerUserId = givenVerifiedIdToken(AuthProvider.APPLE, "apple-id-token")
                val memberId = insertMember(AuthProvider.APPLE, providerUserId, "ACTIVE")
                givenExchangedAuthorizationCode("first-code", subject = providerUserId, refreshToken = "apple-refresh-token-old")
                socialLoginUseCase.loginWithApple("apple-id-token", "first-code")
                givenExchangedAuthorizationCode("second-code", subject = providerUserId, refreshToken = "apple-refresh-token-new")

                // when
                val result = socialLoginUseCase.loginWithApple("apple-id-token", "second-code")

                // then
                result.shouldBeInstanceOf<SocialLoginResult.Authenticated>()
                assertSoftly {
                    countAppleRefreshTokens(memberId) shouldBe 1
                    decryptAppleRefreshToken(findEncryptedAppleRefreshToken(memberId), memberId) shouldBe "apple-refresh-token-new"
                    countSessions(memberId) shouldBe 2
                }
            }

            test("교환 응답의 ID 토큰이 다른 사용자이면 401 AUTH_SOCIAL_AUTHENTICATION_FAILED로 거절하고 회원과 토큰을 저장하지 않는다") {
                // given
                val providerUserId = givenVerifiedIdToken(AuthProvider.APPLE, "apple-id-token")
                givenExchangedAuthorizationCode("authorization-code", subject = "other-apple-user", refreshToken = "apple-refresh-token")

                // when
                val failure =
                    shouldThrow<BusinessException> { socialLoginUseCase.loginWithApple("apple-id-token", "authorization-code") }

                // then
                failure.errorCode shouldBe AuthErrorCode.SOCIAL_AUTHENTICATION_FAILED
                verifyNoInteractions(memberRepository)
                findMembers(AuthProvider.APPLE, providerUserId).size shouldBe 0
            }

            test("애플 ID 토큰 검증에 실패하면 인가 코드를 교환하지 않고 회원을 조회하지 않는다") {
                // given
                `when`(socialIdTokenPort.verify(AuthProvider.APPLE, "invalid-id-token"))
                    .thenThrow(BusinessException(AuthErrorCode.SOCIAL_AUTHENTICATION_FAILED))

                // when
                val failure =
                    shouldThrow<BusinessException> { socialLoginUseCase.loginWithApple("invalid-id-token", "authorization-code") }

                // then
                failure.errorCode shouldBe AuthErrorCode.SOCIAL_AUTHENTICATION_FAILED
                verifyNoInteractions(appleAuthorizationPort, memberRepository)
            }

            test("인가 코드 교환이 실패하면 같은 오류로 실패하고 회원을 조회하지 않는다") {
                // given
                givenVerifiedIdToken(AuthProvider.APPLE, "apple-id-token")
                val errorCodes = listOf(AuthErrorCode.SOCIAL_AUTHENTICATION_FAILED, AuthErrorCode.SOCIAL_PROVIDER_UNAVAILABLE)

                // when
                val failures =
                    errorCodes.map { errorCode ->
                        doThrow(BusinessException(errorCode)).`when`(appleAuthorizationPort).exchangeAuthorizationCode("authorization-code")
                        shouldThrow<BusinessException> { socialLoginUseCase.loginWithApple("apple-id-token", "authorization-code") }
                    }

                // then
                failures.map { it.errorCode } shouldBe errorCodes
                verifyNoInteractions(memberRepository)
            }

            test("주기 삭제가 먼저 잠근 가입 중 애플 회원으로 로그인하면 삭제가 끝난 뒤 새 가입 중 회원에 애플 Refresh Token을 저장한다") {
                // given
                val providerUserId = givenVerifiedIdToken(AuthProvider.APPLE, "apple-id-token")
                val expiredMemberId = insertMember(AuthProvider.APPLE, providerUserId, "PENDING", issuedBefore = Duration.ofHours(25))
                jdbc.update(
                    "INSERT INTO apple_refresh_token (member_id, encrypted_refresh_token, created_at, updated_at) " +
                        "VALUES (?, 'encrypted-old', now(), now())",
                    expiredMemberId,
                )
                givenExchangedAuthorizationCode("authorization-code", subject = providerUserId, refreshToken = "apple-refresh-token-new")
                val executor = Executors.newSingleThreadExecutor()

                // when
                val result =
                    try {
                        dataSource.connection.use { connection ->
                            connection.autoCommit = false
                            // 주기 삭제가 회원 행과 애플 Refresh Token을 지우고 아직 커밋하지 않은 상태입니다.
                            connection.createStatement().use { it.execute(DELETE_EXPIRED_PENDING_MEMBERS_SQL) }
                            val login =
                                executor.submit(Callable { socialLoginUseCase.loginWithApple("apple-id-token", "authorization-code") })
                            awaitLockWaiters(connection)
                            connection.commit()
                            login.get(20, TimeUnit.SECONDS)
                        }
                    } finally {
                        executor.shutdownNow()
                    }

                // then
                val registrationRequired = result.shouldBeInstanceOf<SocialLoginResult.RegistrationRequired>()
                val memberId = findMembers(AuthProvider.APPLE, providerUserId).single()["id"] as Long
                assertSoftly {
                    (memberId != expiredMemberId) shouldBe true
                    claims(registrationRequired.registrationToken)["sub"] shouldBe memberId.toString()
                    countAppleRefreshTokens(expiredMemberId) shouldBe 0
                    decryptAppleRefreshToken(findEncryptedAppleRefreshToken(memberId), memberId) shouldBe "apple-refresh-token-new"
                }
            }
        }
    }

    private fun givenExchangedAuthorizationCode(
        authorizationCode: String,
        subject: String,
        refreshToken: String,
    ) {
        `when`(appleAuthorizationPort.exchangeAuthorizationCode(authorizationCode))
            .thenReturn(AppleAuthorizationResult(subject = subject, refreshToken = refreshToken))
    }

    private fun findEncryptedAppleRefreshToken(memberId: Long): String =
        checkNotNull(
            jdbc.queryForObject(
                "SELECT encrypted_refresh_token FROM apple_refresh_token WHERE member_id = ?",
                String::class.java,
                memberId,
            ),
        )

    private fun countAppleRefreshTokens(memberId: Long): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM apple_refresh_token WHERE member_id = ?", Int::class.java, memberId))

    /** 저장 형식 base64(12바이트 nonce + AES-256-GCM 암호문과 태그), AAD `apple_refresh_token:{memberId}`를 테스트 프로필 키로 직접 복호화합니다. */
    private fun decryptAppleRefreshToken(
        encrypted: String,
        memberId: Long,
    ): String {
        val bytes = Base64.getDecoder().decode(encrypted)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(Base64.getDecoder().decode(TEST_TOKEN_ENCRYPTION_KEY), "AES"),
            GCMParameterSpec(128, bytes, 0, 12),
        )
        cipher.updateAAD("apple_refresh_token:$memberId".toByteArray())
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }

    private fun givenVerifiedIdToken(
        provider: AuthProvider,
        idToken: String,
    ): String {
        val providerUserId = "test-${UUID.randomUUID()}"
        providerUserIds.add(providerUserId)
        `when`(socialIdTokenPort.verify(provider, idToken)).thenReturn(SocialIdentity(subject = providerUserId))
        return providerUserId
    }

    /** [issuedBefore]는 마지막 가입 전용 토큰 발급 시각이 지금보다 얼마나 앞서는지입니다. */
    private fun insertMember(
        provider: AuthProvider,
        providerUserId: String,
        status: String,
        issuedBefore: Duration = Duration.ZERO,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO member " +
                    "(social_provider, social_provider_user_id, status, registration_token_issued_at, created_at, updated_at) " +
                    "VALUES (?::auth_provider, ?, ?::member_status, now() - make_interval(secs => ?), now(), now()) RETURNING id",
                Long::class.java,
                provider.name,
                providerUserId,
                status,
                issuedBefore.toSeconds(),
            ),
        )

    private fun findRegistrationTokenIssuedAt(memberId: Long): Instant? =
        jdbc.queryForObject("SELECT registration_token_issued_at FROM member WHERE id = ?", Timestamp::class.java, memberId)?.toInstant()

    /** JWT는 발급 시각을 초 단위로 내리고 DB는 마이크로초로 반올림하므로, 저장한 발급 시각은 [token]의 발급 시각부터 1초 안입니다. */
    private fun Instant?.shouldBeIssueTimeOf(token: String) {
        val tokenIssuedAt =
            SignedJWT
                .parse(token)
                .jwtClaimsSet.issueTime
                .toInstant()
        checkNotNull(this) shouldBeGreaterThanOrEqualTo tokenIssuedAt
        this shouldBeLessThanOrEqualTo tokenIssuedAt.plusSeconds(1)
    }

    private fun findMembers(
        provider: AuthProvider,
        providerUserId: String,
    ): List<Map<String, Any?>> =
        jdbc.queryForList(
            "SELECT id, status::text AS status FROM member WHERE social_provider = ?::auth_provider AND social_provider_user_id = ?",
            provider.name,
            providerUserId,
        )

    private fun countSessions(memberId: Long): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM auth_session WHERE member_id = ?", Int::class.java, memberId))

    private fun claims(token: String): Map<String, Any?> {
        val claims = SignedJWT.parse(token).jwtClaimsSet
        return mapOf("sub" to claims.subject, "token_type" to claims.getStringClaim("token_type"))
    }

    companion object {
        /** `application-test.yml`의 `app.auth.token-encryption.key`입니다. */
        private const val TEST_TOKEN_ENCRYPTION_KEY = "YmlsbGl0LXRlc3Qtb25seS10b2tlbi1lbmMta2V5ISE="

        /** 개발 환경의 pg_cron 작업이 실행하는 SQL입니다. */
        private const val DELETE_EXPIRED_PENDING_MEMBERS_SQL = "SELECT delete_expired_pending_members(INTERVAL '24 hours')"
    }
}
