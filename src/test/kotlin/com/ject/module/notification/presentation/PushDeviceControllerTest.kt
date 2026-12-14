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
class PushDeviceControllerTest : IntegrationTestSupport() {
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
                jdbc.update("DELETE FROM push_device WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
        }

        context("PUT /api/v1/me/push-token") {
            test("회원이 Expo 푸시 토큰을 보내면 204를 받고 토큰이 저장된다") {
                // given
                val memberId = createMember()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = put("""{"pushToken":"ExponentPushToken[controller-phone]"}""", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 204
                    response.body() shouldBe ""
                    jdbc.queryForList("SELECT push_token FROM push_device WHERE member_id = ?", String::class.java, memberId) shouldBe
                        listOf("ExponentPushToken[controller-phone]")
                }
            }

            test("Expo 푸시 토큰 형식이 아니면 400 COMMON_INVALID_REQUEST와 pushToken 필드 오류를 받고 저장하지 않는다") {
                // given
                val memberId = createMember()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = put("""{"pushToken":"fcm-device-token"}""", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 400
                    body(response) shouldBe
                        mapOf(
                            "code" to "COMMON_INVALID_REQUEST",
                            "message" to "요청이 올바르지 않습니다.",
                            "errors" to listOf(mapOf("field" to "pushToken", "reason" to "Expo 푸시 토큰 형식이 아닙니다.")),
                        )
                    jdbc.queryForObject("SELECT count(*) FROM push_device WHERE member_id = ?", Long::class.java, memberId) shouldBe 0
                }
            }

            test("pushToken 필드가 없으면 400 COMMON_INVALID_REQUEST를 받고 저장하지 않는다") {
                // given
                val memberId = createMember()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = put("{}", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 400
                    body(response)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    jdbc.queryForObject("SELECT count(*) FROM push_device WHERE member_id = ?", Long::class.java, memberId) shouldBe 0
                }
            }

            test("pushToken이 255자를 넘으면 400 COMMON_INVALID_REQUEST와 pushToken 필드 오류를 받고 저장하지 않는다") {
                // given
                val memberId = createMember()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken
                val pushToken = "ExponentPushToken[" + "a".repeat(237) + "]"

                // when
                val response = put("""{"pushToken":"$pushToken"}""", accessToken)

                // then
                assertSoftly {
                    pushToken.length shouldBe 256
                    response.statusCode() shouldBe 400
                    body(response)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    ((body(response)["errors"] as List<*>).single() as Map<*, *>)["field"] shouldBe "pushToken"
                    jdbc.queryForObject("SELECT count(*) FROM push_device WHERE member_id = ?", Long::class.java, memberId) shouldBe 0
                }
            }

            test("Access Token 없이 요청하면 401 COMMON_UNAUTHORIZED를 받는다") {
                // when
                val response = put("""{"pushToken":"ExponentPushToken[anonymous]"}""", accessToken = null)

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

    private fun put(
        requestBody: String,
        accessToken: String?,
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder(URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}$PUSH_TOKEN_PATH"))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(requestBody))
        accessToken?.let { request.header("Authorization", "Bearer $it") }
        return httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun body(response: HttpResponse<String>): Map<*, *> = jsonMapper.readValue(response.body(), Map::class.java)

    companion object {
        private const val PUSH_TOKEN_PATH = "/api/v1/me/push-token"
    }
}
