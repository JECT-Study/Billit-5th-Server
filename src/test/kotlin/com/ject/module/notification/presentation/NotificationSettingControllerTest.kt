package com.ject.module.notification.presentation

import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.env.Environment
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NotificationSettingControllerTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var environment: Environment

    @Autowired
    private lateinit var jsonMapper: JsonMapper

    @Autowired
    private lateinit var authTokenCreator: AuthTokenCreator

    private val httpClient = HttpClient.newHttpClient()
    private val memberIds = mutableListOf<Long>()

    init {
        afterEach {
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM login_history WHERE member_id = ?", id)
                jdbc.update("DELETE FROM notification_setting WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
        }

        context("GET /api/v1/me/notification-settings") {
            test("설정을 바꾼 적이 없는 회원은 세 설정 모두 true를 받고 행은 만들지 않는다") {
                // given
                val memberId = createMember()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = send("GET", requestBody = null, accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response)["data"] shouldBe settings(settlement = true, received = true, expense = true)
                    countSettings(memberId) shouldBe 0
                }
            }

            test("Access Token 없이 요청하면 401 COMMON_UNAUTHORIZED를 받는다") {
                // when
                val response = send("GET", requestBody = null, accessToken = null)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 401
                    body(response)["code"] shouldBe "COMMON_UNAUTHORIZED"
                }
            }
        }

        context("PATCH /api/v1/me/notification-settings") {
            test("처음 수정하면 보낸 설정만 바꾸고 생략한 설정은 true로 저장한다") {
                // given
                val memberId = createMember()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = send("PATCH", """{"isExpensePushEnabled":false}""", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response)["data"] shouldBe settings(settlement = true, received = true, expense = false)
                    body(send("GET", requestBody = null, accessToken))["data"] shouldBe
                        settings(settlement = true, received = true, expense = false)
                }
            }

            test("다시 수정하면 보낸 설정만 바꾸고 앞서 바꾼 설정은 유지한다") {
                // given
                val memberId = createMember()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken
                send("PATCH", """{"isExpensePushEnabled":false}""", accessToken)

                // when
                val response = send("PATCH", """{"isSettlementPushEnabled":false,"isReceivedPushEnabled":false}""", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response)["data"] shouldBe settings(settlement = false, received = false, expense = false)
                }
            }

            test("필드를 하나도 보내지 않으면 바꾸지 않고 현재 설정을 받는다") {
                // given
                val memberId = createMember()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = send("PATCH", "{}", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response)["data"] shouldBe settings(settlement = true, received = true, expense = true)
                    countSettings(memberId) shouldBe 0
                }
            }

            test("필드 값으로 null을 보내면 400 COMMON_INVALID_REQUEST를 받고 설정을 바꾸지 않는다") {
                // given
                val memberId = createMember()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = send("PATCH", """{"isSettlementPushEnabled":null,"isExpensePushEnabled":false}""", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 400
                    body(response)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    countSettings(memberId) shouldBe 0
                }
            }

            test("필드 값을 불리언으로 읽을 수 없으면 400 COMMON_INVALID_REQUEST를 받고 설정을 바꾸지 않는다") {
                // given
                val memberId = createMember()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = send("PATCH", """{"isExpensePushEnabled":"off"}""", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 400
                    body(response)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    countSettings(memberId) shouldBe 0
                }
            }

            test("Access Token 없이 요청하면 401 COMMON_UNAUTHORIZED를 받는다") {
                // when
                val response = send("PATCH", """{"isExpensePushEnabled":false}""", accessToken = null)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 401
                    body(response)["code"] shouldBe "COMMON_UNAUTHORIZED"
                }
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

    private fun settings(
        settlement: Boolean,
        received: Boolean,
        expense: Boolean,
    ): Map<String, Boolean> =
        mapOf("isSettlementPushEnabled" to settlement, "isReceivedPushEnabled" to received, "isExpensePushEnabled" to expense)

    private fun countSettings(memberId: Long): Long =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM notification_setting WHERE member_id = ?", Long::class.java, memberId))

    private fun send(
        method: String,
        requestBody: String?,
        accessToken: String?,
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder(URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}$SETTINGS_PATH"))
                .header("Content-Type", "application/json")
                .method(method, requestBody?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody())
        accessToken?.let { request.header("Authorization", "Bearer $it") }
        return httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun body(response: HttpResponse<String>): Map<*, *> = jsonMapper.readValue(response.body(), Map::class.java)

    companion object {
        private const val SETTINGS_PATH = "/api/v1/me/notification-settings"
    }
}
