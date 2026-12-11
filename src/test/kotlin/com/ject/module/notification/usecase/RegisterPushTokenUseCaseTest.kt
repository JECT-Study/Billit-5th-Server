package com.ject.module.notification.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.module.auth.usecase.LogoutUseCase
import com.ject.module.member.usecase.WithdrawMemberUseCase
import com.ject.support.IntegrationTestSupport
import com.nimbusds.jwt.SignedJWT
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RegisterPushTokenUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var registerPushTokenUseCase: RegisterPushTokenUseCase

    @Autowired
    private lateinit var authTokenCreator: AuthTokenCreator

    @Autowired
    private lateinit var logoutUseCase: LogoutUseCase

    @Autowired
    private lateinit var withdrawMemberUseCase: WithdrawMemberUseCase

    private val memberIds = mutableListOf<Long>()

    init {
        afterEach {
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM login_history WHERE member_id = ?", id)
                jdbc.update("DELETE FROM push_device WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
        }

        test("회원이 토큰을 등록하면 현재 로그인 세션에 토큰을 저장한다") {
            // given
            val memberId = createMember()
            val sessionId = sessionId(authTokenCreator.createMemberTokens(memberId).accessToken)

            // when
            registerPushTokenUseCase.register(memberId, sessionId, "ExponentPushToken[first]")

            // then
            devices(memberId) shouldBe listOf(sessionId to "ExponentPushToken[first]")
        }

        test("같은 세션이 다시 등록하면 행 하나를 유지하고 토큰만 바꾼다") {
            // given
            val memberId = createMember()
            val sessionId = sessionId(authTokenCreator.createMemberTokens(memberId).accessToken)
            registerPushTokenUseCase.register(memberId, sessionId, "ExponentPushToken[old]")

            // when
            registerPushTokenUseCase.register(memberId, sessionId, "ExponentPushToken[new]")

            // then
            devices(memberId) shouldBe listOf(sessionId to "ExponentPushToken[new]")
        }

        test("다른 계정의 세션이 같은 토큰을 등록하면 이전 세션의 연결을 지우고 새 세션의 등록 시각으로 저장한다") {
            // given
            val previousMemberId = createMember()
            val previousSessionId = sessionId(authTokenCreator.createMemberTokens(previousMemberId).accessToken)
            registerPushTokenUseCase.register(previousMemberId, previousSessionId, "ExponentPushToken[shared-phone]")
            val previousCreatedAt = createdAt("ExponentPushToken[shared-phone]")
            val nextMemberId = createMember()
            val nextSessionId = sessionId(authTokenCreator.createMemberTokens(nextMemberId).accessToken)

            // when
            registerPushTokenUseCase.register(nextMemberId, nextSessionId, "ExponentPushToken[shared-phone]")

            // then
            assertSoftly {
                devices(previousMemberId) shouldBe emptyList()
                devices(nextMemberId) shouldBe listOf(nextSessionId to "ExponentPushToken[shared-phone]")
                (createdAt("ExponentPushToken[shared-phone]") > previousCreatedAt) shouldBe true
            }
        }

        test("종료된 세션으로 등록하면 401 COMMON_UNAUTHORIZED로 실패하고 토큰을 저장하지 않는다") {
            // given
            val memberId = createMember()
            val sessionId = sessionId(authTokenCreator.createMemberTokens(memberId).accessToken)
            jdbc.update("UPDATE auth_session SET revoked_at = now() WHERE id = ?", sessionId)

            // when
            val failure =
                shouldThrow<BusinessException> { registerPushTokenUseCase.register(memberId, sessionId, "ExponentPushToken[revoked]") }

            // then
            assertSoftly {
                failure.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
                devices(memberId) shouldBe emptyList()
            }
        }

        test("다른 계정의 두 세션이 같은 토큰을 동시에 등록하면 둘 다 성공하고 토큰은 한 세션에만 남는다") {
            repeat(REPEAT_COUNT) {
                // given
                val firstMemberId = createMember()
                val firstSessionId = sessionId(authTokenCreator.createMemberTokens(firstMemberId).accessToken)
                val secondMemberId = createMember()
                val secondSessionId = sessionId(authTokenCreator.createMemberTokens(secondMemberId).accessToken)
                val pushToken = "ExponentPushToken[race-$it]"

                // when
                val failures =
                    runConcurrently(
                        { registerPushTokenUseCase.register(firstMemberId, firstSessionId, pushToken) },
                        { registerPushTokenUseCase.register(secondMemberId, secondSessionId, pushToken) },
                    )

                // then
                assertSoftly {
                    failures shouldBe listOf(null, null)
                    countByToken(pushToken) shouldBe 1
                }
            }
        }

        test("로그아웃과 토큰 등록을 동시에 요청해도 종료된 세션에 토큰이 남지 않는다") {
            repeat(REPEAT_COUNT) {
                // given
                val memberId = createMember()
                val tokens = authTokenCreator.createMemberTokens(memberId)
                val sessionId = sessionId(tokens.accessToken)
                val pushToken = "ExponentPushToken[logout-race-$it]"

                // when
                val failures =
                    runConcurrently(
                        { registerPushTokenUseCase.register(memberId, sessionId, pushToken) },
                        { logoutUseCase.logoutByRefreshToken(tokens.refreshToken) },
                    )

                // then
                assertSoftly {
                    failures[1] shouldBe null
                    devices(memberId) shouldBe emptyList()
                }
            }
        }

        test("탈퇴와 토큰 등록을 동시에 요청해도 탈퇴는 성공하고 토큰이 남지 않는다") {
            repeat(REPEAT_COUNT) {
                // given
                val memberId = createMember()
                val sessionId = sessionId(authTokenCreator.createMemberTokens(memberId).accessToken)
                val pushToken = "ExponentPushToken[withdraw-race-$it]"

                // when
                val failures =
                    runConcurrently(
                        { registerPushTokenUseCase.register(memberId, sessionId, pushToken) },
                        { withdrawMemberUseCase.withdraw(memberId, emptySet(), null) },
                    )

                // then
                assertSoftly {
                    failures[1] shouldBe null
                    devices(memberId) shouldBe emptyList()
                }
            }
        }

        test("한 기기의 로그아웃과 다른 기기의 탈퇴를 동시에 요청해도 교착 상태 없이 탈퇴하고 토큰과 세션이 남지 않는다") {
            repeat(REPEAT_COUNT) {
                // given
                val memberId = createMember()
                val phone = authTokenCreator.createMemberTokens(memberId)
                val tablet = authTokenCreator.createMemberTokens(memberId)
                registerPushTokenUseCase.register(memberId, sessionId(phone.accessToken), "ExponentPushToken[logout-withdraw-phone-$it]")
                registerPushTokenUseCase.register(memberId, sessionId(tablet.accessToken), "ExponentPushToken[logout-withdraw-tablet-$it]")

                // when
                val failures =
                    runConcurrently(
                        { logoutUseCase.logoutByRefreshToken(phone.refreshToken) },
                        { withdrawMemberUseCase.withdraw(memberId, emptySet(), null) },
                    )

                // then
                assertSoftly {
                    // 탈퇴가 먼저 커밋되면 로그아웃할 세션이 없어 401입니다.
                    (failures[0] == null || (failures[0] as? BusinessException)?.errorCode == CommonErrorCode.UNAUTHORIZED) shouldBe true
                    failures[1] shouldBe null
                    devices(memberId) shouldBe emptyList()
                    jdbc.queryForObject("SELECT count(*) FROM auth_session WHERE member_id = ?", Long::class.java, memberId) shouldBe 0
                }
            }
        }

        test("다른 회원의 세션으로 등록하면 401 COMMON_UNAUTHORIZED로 실패하고 그 세션의 토큰을 바꾸지 않는다") {
            // given
            val ownerId = createMember()
            val ownerSessionId = sessionId(authTokenCreator.createMemberTokens(ownerId).accessToken)
            registerPushTokenUseCase.register(ownerId, ownerSessionId, "ExponentPushToken[owner]")
            val otherId = createMember()

            // when
            val failure =
                shouldThrow<BusinessException> { registerPushTokenUseCase.register(otherId, ownerSessionId, "ExponentPushToken[other]") }

            // then
            assertSoftly {
                failure.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
                devices(ownerId) shouldBe listOf(ownerSessionId to "ExponentPushToken[owner]")
            }
        }
    }

    private fun createMember(): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, created_at, updated_at) VALUES ('GOOGLE', 'ACTIVE', now(), now()) RETURNING id",
                    Long::class.java,
                ),
            )
        memberIds.add(id)
        return id
    }

    /** 작업들을 동시에 시작하고, 각 작업이 던진 예외를 순서대로 반환합니다. 성공한 작업은 `null`입니다. */
    private fun runConcurrently(vararg tasks: () -> Unit): List<Throwable?> {
        val barrier = CyclicBarrier(tasks.size)
        val executor = Executors.newFixedThreadPool(tasks.size)
        try {
            return tasks
                .map { task ->
                    executor.submit(
                        Callable {
                            barrier.await()
                            runCatching { task() }.exceptionOrNull()
                        },
                    )
                }.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            executor.shutdown()
        }
    }

    private fun createdAt(pushToken: String): java.time.Instant =
        checkNotNull(
            jdbc.queryForObject("SELECT created_at FROM push_device WHERE push_token = ?", java.time.OffsetDateTime::class.java, pushToken),
        ).toInstant()

    private fun countByToken(pushToken: String): Long =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM push_device WHERE push_token = ?", Long::class.java, pushToken))

    private fun sessionId(token: String): UUID = UUID.fromString(SignedJWT.parse(token).jwtClaimsSet.getStringClaim("sid"))

    private fun devices(memberId: Long): List<Pair<UUID, String>> =
        jdbc.query("SELECT auth_session_id, push_token FROM push_device WHERE member_id = ? ORDER BY id", { rs, _ ->
            rs.getObject("auth_session_id", UUID::class.java) to rs.getString("push_token")
        }, memberId)

    companion object {
        private const val REPEAT_COUNT = 10
    }
}
