package com.ject.module.notification.presentation

import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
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
                jdbc.update("DELETE FROM notification WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member_consent WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
            jdbc.update("DELETE FROM policy")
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

            test("마케팅 알림을 켜면 동의 시각과 설정 경로의 동의 이력을 저장하고 수신 동의 알림을 알림함에 저장한다") {
                // given
                val memberId = createMember()
                val policyId = createMarketingPolicy()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response =
                    send("PATCH", """{"isMarketingPushEnabled":true,"platform":"IOS","appVersion":"1.0.0"}""", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response)["data"] shouldBe settings(settlement = true, received = true, expense = true, marketing = true)
                    body(send("GET", requestBody = null, accessToken))["data"] shouldBe
                        settings(settlement = true, received = true, expense = true, marketing = true)
                    marketingAgreedAt(memberId).shouldNotBeNull()
                    consents(memberId) shouldBe listOf(listOf(policyId, "PUSH", true, "SETTINGS", "IOS", "1.0.0"))
                    awaitMarketingNotifications(memberId, expected = 1) shouldBe 1
                    countSettings(memberId) shouldBe 0
                }
            }

            test("이미 켜진 마케팅 알림을 다시 켜면 동의 이력도 알림도 추가하지 않고, 끄면 동의 시각을 비우고 철회 이력만 추가한다") {
                // given
                val memberId = createMember()
                val policyId = createMarketingPolicy()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken
                val turnOn = """{"isMarketingPushEnabled":true,"platform":"ANDROID","appVersion":"1.0.0"}"""
                send("PATCH", turnOn, accessToken)
                awaitMarketingNotifications(memberId, expected = 1)

                // when
                val again = send("PATCH", turnOn, accessToken)
                val rowsAfterAgain = consents(memberId).size
                val off =
                    send("PATCH", """{"isMarketingPushEnabled":false,"platform":"ANDROID","appVersion":"1.0.1"}""", accessToken)
                Thread.sleep(300)

                // then
                assertSoftly {
                    again.statusCode() shouldBe 200
                    rowsAfterAgain shouldBe 1
                    off.statusCode() shouldBe 200
                    body(off)["data"] shouldBe settings(settlement = true, received = true, expense = true, marketing = false)
                    marketingAgreedAt(memberId).shouldBeNull()
                    consents(memberId) shouldBe
                        listOf(
                            listOf(policyId, "PUSH", true, "SETTINGS", "ANDROID", "1.0.0"),
                            listOf(policyId, "PUSH", false, "SETTINGS", "ANDROID", "1.0.1"),
                        )
                    countMarketingNotifications(memberId) shouldBe 1
                }
            }

            test("마케팅 알림을 보내면서 기기 정보가 없거나 올바르지 않으면 400 COMMON_INVALID_REQUEST를 받고 아무것도 바꾸지 않는다") {
                // given
                val memberId = createMember()
                createMarketingPolicy()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken
                val invalidBodies =
                    listOf(
                        """{"isMarketingPushEnabled":true}""",
                        """{"isMarketingPushEnabled":true,"platform":"IOS"}""",
                        """{"isMarketingPushEnabled":true,"platform":"IOS","appVersion":" "}""",
                        """{"isMarketingPushEnabled":true,"platform":"WEB","appVersion":"1.0.0"}""",
                        """{"isMarketingPushEnabled":null,"platform":"IOS","appVersion":"1.0.0"}""",
                    )

                // when
                val responses = invalidBodies.map { send("PATCH", it, accessToken) }

                // then
                assertSoftly {
                    responses.map { it.statusCode() } shouldBe List(invalidBodies.size) { 400 }
                    marketingAgreedAt(memberId).shouldBeNull()
                    consents(memberId) shouldBe emptyList()
                }
            }

            test("현재 마케팅 약관이 없으면 500으로 응답하고 마케팅 알림을 켜지 않는다") {
                // given
                val memberId = createMember()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response =
                    send("PATCH", """{"isMarketingPushEnabled":true,"platform":"IOS","appVersion":"1.0.0"}""", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 500
                    marketingAgreedAt(memberId).shouldBeNull()
                    countMarketingNotifications(memberId) shouldBe 0
                }
            }

            test("탈퇴한 회원이 마케팅 알림을 켜면 401 COMMON_UNAUTHORIZED를 받고 동의 시각과 동의 이력을 남기지 않는다") {
                // given
                val memberId = createMember()
                createMarketingPolicy()
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken
                jdbc.update("UPDATE member SET status = 'WITHDRAWN', withdrawn_at = now() WHERE id = ?", memberId)

                // when
                val response =
                    send("PATCH", """{"isMarketingPushEnabled":true,"platform":"IOS","appVersion":"1.0.0"}""", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 401
                    body(response)["code"] shouldBe "COMMON_UNAUTHORIZED"
                    marketingAgreedAt(memberId).shouldBeNull()
                    consents(memberId) shouldBe emptyList()
                    countMarketingNotifications(memberId) shouldBe 0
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
        marketing: Boolean = false,
    ): Map<String, Boolean> =
        mapOf(
            "isSettlementPushEnabled" to settlement,
            "isReceivedPushEnabled" to received,
            "isExpensePushEnabled" to expense,
            "isMarketingPushEnabled" to marketing,
        )

    private fun createMarketingPolicy(): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO policy (type, version, title, content, is_required, effective_at, created_at) " +
                    "VALUES ('MARKETING', 'v1', '마케팅 수신 동의', '약관 전문', false, now() - interval '1 day', now()) RETURNING id",
                Long::class.java,
            ),
        )

    private fun marketingAgreedAt(memberId: Long): Any? =
        jdbc.queryForObject("SELECT marketing_push_agreed_at FROM member WHERE id = ?", Any::class.java, memberId)

    /** 마케팅 동의 이력을 약관 ID, 채널, 동의 여부, 경로, 기기와 앱 버전으로 읽습니다. */
    private fun consents(memberId: Long): List<List<Any?>> =
        jdbc
            .queryForList(
                "SELECT policy_id, channel::text AS channel, agreed, source::text AS source, platform::text AS platform, app_version " +
                    "FROM member_consent WHERE member_id = ?",
                memberId,
            ).map { listOf(it["policy_id"], it["channel"], it["agreed"], it["source"], it["platform"], it["app_version"]) }

    /** 커밋한 뒤 별도 스레드에서 저장하는 마케팅 수신 동의 알림을 [expected]건이 될 때까지 최대 5초 기다려 건수를 반환합니다. */
    private fun awaitMarketingNotifications(
        memberId: Long,
        expected: Int,
    ): Int {
        val deadline = System.currentTimeMillis() + 5_000
        var count = countMarketingNotifications(memberId)
        while (count < expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
            count = countMarketingNotifications(memberId)
        }
        return count
    }

    private fun countMarketingNotifications(memberId: Long): Int =
        checkNotNull(
            jdbc.queryForObject(
                "SELECT count(*) FROM notification WHERE member_id = ? AND type = 'MARKETING_AGREED'",
                Int::class.java,
                memberId,
            ),
        )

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
