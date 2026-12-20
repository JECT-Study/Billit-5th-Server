package com.ject.global.logging

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.env.Environment
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HttpLoggingIntegrationTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var environment: Environment

    @Autowired
    private lateinit var authTokenCreator: AuthTokenCreator

    private val logger = LoggerFactory.getLogger(HttpLoggingFilter::class.java) as Logger

    // 완료 로그는 응답을 보낸 뒤 서버 스레드가 남기므로 기다려서 읽는다.
    private val events = LinkedBlockingQueue<ILoggingEvent>()
    private val appender =
        object : AppenderBase<ILoggingEvent>() {
            override fun append(event: ILoggingEvent) {
                events.put(event)
            }
        }
    private var memberId = 0L

    init {
        beforeTest {
            events.clear()
            appender.start()
            logger.addAppender(appender)
            memberId =
                checkNotNull(
                    jdbc.queryForObject(
                        "INSERT INTO member (social_provider, status, created_at, updated_at) VALUES ('GOOGLE', 'ACTIVE', now(), now()) RETURNING id",
                        Long::class.java,
                    ),
                )
        }

        afterTest {
            logger.detachAppender(appender)
            appender.stop()
            jdbc.update("DELETE FROM login_history WHERE member_id = ?", memberId)
            jdbc.update("DELETE FROM auth_session WHERE member_id = ?", memberId)
            jdbc.update("DELETE FROM member WHERE id = ?", memberId)
        }

        test("인증된 요청이 거절되면 완료 로그에 응답과 같은 오류 코드와 회원 ID를 남긴다") {
            // when
            val status =
                get(
                    "/api/v1/trip-invitations",
                    authTokenCreator.createMemberTokens(memberId).accessToken,
                ).statusCode()

            // then
            val fields = completedRequestFields()
            assertSoftly {
                status shouldBe 400
                fields["error_code"] shouldBe "COMMON_INVALID_REQUEST"
                fields["error_fields"] shouldBe "code"
                fields["member_id"] shouldBe memberId.toString()
            }
        }

        test("인증된 요청이 성공하면 회원 ID만 남긴다") {
            // when
            val status =
                get(
                    "/api/v1/me/notifications/unread-count",
                    authTokenCreator.createMemberTokens(memberId).accessToken,
                ).statusCode()

            // then
            val fields = completedRequestFields()
            assertSoftly {
                status shouldBe 200
                fields.containsKey("error_code") shouldBe false
                fields["member_id"] shouldBe memberId.toString()
            }
        }

        test("인증하지 않은 요청에는 오류 코드와 인증 실패 이유를 남기고 회원 ID 필드가 없다") {
            // when
            val status = get("/api/v1/trips", null).statusCode()

            // then
            val fields = completedRequestFields()
            assertSoftly {
                status shouldBe 401
                fields["error_code"] shouldBe "COMMON_UNAUTHORIZED"
                fields["auth_failure"] shouldBe "NO_TOKEN"
                fields.containsKey("member_id") shouldBe false
            }
        }

        test("종료된 세션의 토큰이면 인증 실패 이유에 검증기의 설명을 남긴다") {
            // given
            val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken
            jdbc.update("UPDATE auth_session SET revoked_at = now() WHERE member_id = ?", memberId)

            // when
            get("/api/v1/trips", accessToken)

            // then
            completedRequestFields()["auth_failure"] shouldBe "The session is not active"
        }

        test("형식이 잘못된 토큰이면 인증 실패 이유에 토큰 내용을 남기지 않는다") {
            // when
            get("/api/v1/trips", "secret-header.secret-payload.secret-signature")

            // then
            completedRequestFields()["auth_failure"].toString() shouldNotContain "secret"
        }
    }

    private fun completedRequestFields(): Map<String, Any?> =
        events
            .poll(5, TimeUnit.SECONDS)
            .shouldNotBeNull()
            .keyValuePairs
            .associate { it.key to it.value }

    private fun get(
        path: String,
        accessToken: String?,
    ): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}$path"))
        accessToken?.let { request.header("Authorization", "Bearer $it") }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())
    }
}
