package com.ject.module.auth.usecase

import com.ject.global.error.BusinessException
import com.ject.module.auth.domain.AppleRefreshTokenRepository
import com.ject.module.auth.domain.AuthErrorCode
import com.ject.module.auth.usecase.port.AppleAuthorizationPort
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.mockito.MockitoBean

class RetryAppleAuthorizationRevokeUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var retryAppleAuthorizationRevokeUseCase: RetryAppleAuthorizationRevokeUseCase

    @Autowired
    private lateinit var appleRefreshTokenRepository: AppleRefreshTokenRepository

    @MockitoBean
    private lateinit var appleAuthorizationPort: AppleAuthorizationPort

    private val memberIds = mutableListOf<Long>()

    init {
        afterEach {
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM apple_refresh_token WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
        }

        test("탈퇴 회원의 남은 토큰으로 연결 해제를 다시 요청하고 성공하면 토큰을 삭제한다") {
            // given
            val memberId = createAppleMember("WITHDRAWN")
            appleRefreshTokenRepository.save(memberId, "apple-refresh-token")

            // when
            retryAppleAuthorizationRevokeUseCase.retry()

            // then
            assertSoftly {
                verify(appleAuthorizationPort).revokeRefreshToken("apple-refresh-token")
                countAppleRefreshTokens(memberId) shouldBe 0
            }
        }

        test("한 회원의 연결 해제가 실패하면 그 토큰을 남기고 다음 회원을 처리한다") {
            // given
            val failedMemberId = createAppleMember("WITHDRAWN")
            val nextMemberId = createAppleMember("WITHDRAWN")
            appleRefreshTokenRepository.save(failedMemberId, "apple-refresh-token-failed")
            appleRefreshTokenRepository.save(nextMemberId, "apple-refresh-token-next")
            doThrow(BusinessException(AuthErrorCode.SOCIAL_PROVIDER_UNAVAILABLE))
                .`when`(appleAuthorizationPort)
                .revokeRefreshToken("apple-refresh-token-failed")

            // when
            retryAppleAuthorizationRevokeUseCase.retry()

            // then
            assertSoftly {
                countAppleRefreshTokens(failedMemberId) shouldBe 1
                verify(appleAuthorizationPort).revokeRefreshToken("apple-refresh-token-next")
                countAppleRefreshTokens(nextMemberId) shouldBe 0
            }
        }

        test("탈퇴 회원의 토큰을 복호화하지 못하면 애플을 호출하지 않고 토큰을 삭제한다") {
            // given
            val memberId = createAppleMember("WITHDRAWN")
            jdbc.update(
                "INSERT INTO apple_refresh_token (member_id, encrypted_refresh_token, created_at, updated_at) VALUES (?, ?, now(), now())",
                memberId,
                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            )

            // when
            retryAppleAuthorizationRevokeUseCase.retry()

            // then
            assertSoftly {
                verifyNoInteractions(appleAuthorizationPort)
                countAppleRefreshTokens(memberId) shouldBe 0
            }
        }

        test("탈퇴하지 않은 회원의 토큰은 연결 해제를 요청하지 않고 남긴다") {
            // given
            val memberId = createAppleMember("ACTIVE")
            appleRefreshTokenRepository.save(memberId, "apple-refresh-token")

            // when
            retryAppleAuthorizationRevokeUseCase.retry()

            // then
            assertSoftly {
                verify(appleAuthorizationPort, never()).revokeRefreshToken("apple-refresh-token")
                countAppleRefreshTokens(memberId) shouldBe 1
            }
        }
    }

    private fun createAppleMember(status: String): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, created_at, updated_at) VALUES ('APPLE', ?::member_status, now(), now()) RETURNING id",
                    Long::class.java,
                    status,
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun countAppleRefreshTokens(memberId: Long): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM apple_refresh_token WHERE member_id = ?", Int::class.java, memberId))
}
