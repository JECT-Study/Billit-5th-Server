package com.ject.global.logging

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.env.Environment
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppEventControllerTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var environment: Environment

    @Autowired
    private lateinit var authTokenCreator: AuthTokenCreator

    private val logger = LoggerFactory.getLogger(AppEventController::class.java) as Logger
    private val appender = ListAppender<ILoggingEvent>()
    private var memberId = 0L

    init {
        beforeTest {
            appender.list.clear()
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

        test("회원이 앱 이용 기록을 보내면 204를 받고 이벤트마다 회원 ID가 있는 로그를 남긴다") {
            // when
            val response = post(event(name = "\"TripDetailScreen:지출 추가\"") + "," + event(type = "SCREEN", name = "null"))

            // then
            assertSoftly {
                response.statusCode() shouldBe 204
                appender.list.map { log -> log.keyValuePairs.associate { it.key to it.value } } shouldBe
                    listOf(
                        mapOf(
                            "event" to "app_event",
                            "type" to "TAP",
                            "screen" to "/trips/[tripId]",
                            "name" to "TripDetailScreen:지출 추가",
                            "occurred_at" to "2026-12-22T05:00:00Z",
                            "elapsed_ms" to 3200L,
                            "member_id" to memberId.toString(),
                            "user_agent" to USER_AGENT,
                        ),
                        mapOf(
                            "event" to "app_event",
                            "type" to "SCREEN",
                            "screen" to "/trips/[tripId]",
                            "occurred_at" to "2026-12-22T05:00:00Z",
                            "elapsed_ms" to 3200L,
                            "member_id" to memberId.toString(),
                            "user_agent" to USER_AGENT,
                        ),
                    )
            }
        }

        listOf(
            "이벤트가 없으면" to "",
            "이벤트가 50개를 넘으면" to List(51) { event() }.joinToString(","),
            "화면 경로에 쿼리 문자열이 있으면" to event(screen = "/trips?name=x"),
            "이름에 줄바꿈이 있으면" to event(name = "\"a\\nb\""),
            "걸린 시간이 음수면" to event(elapsedMs = -1),
            "종류를 모르면" to event(type = "CLICK"),
        ).forEach { (condition, events) ->
            test("$condition 400을 받고 로그를 남기지 않는다") {
                assertSoftly {
                    post(events).statusCode() shouldBe 400
                    appender.list.shouldBeEmpty()
                }
            }
        }

        test("Access Token이 없으면 401을 받고 로그를 남기지 않는다") {
            assertSoftly {
                post(event(), isAuthenticated = false).statusCode() shouldBe 401
                appender.list.shouldBeEmpty()
            }
        }
    }

    private fun event(
        type: String = "TAP",
        screen: String = "/trips/[tripId]",
        name: String = "\"Button:확인\"",
        elapsedMs: Long = 3200,
    ) = """{"type":"$type","screen":"$screen","name":$name,"occurredAt":"2026-12-22T05:00:00Z","elapsedMs":$elapsedMs}"""

    private fun post(
        events: String,
        isAuthenticated: Boolean = true,
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder(URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}/api/v1/me/app-events"))
                .header("Content-Type", "application/json")
                .header("User-Agent", USER_AGENT)
                .POST(HttpRequest.BodyPublishers.ofString("""{"events":[$events]}"""))
        if (isAuthenticated) {
            request.header("Authorization", "Bearer ${authTokenCreator.createMemberTokens(memberId).accessToken}")
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    companion object {
        private const val USER_AGENT = "Billit/1.0.0+ab12cd34 (Android 16; SM-S921N)"
    }
}
