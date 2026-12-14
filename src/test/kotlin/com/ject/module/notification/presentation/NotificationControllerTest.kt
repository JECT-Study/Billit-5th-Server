package com.ject.module.notification.presentation

import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.env.Environment
import org.springframework.test.context.bean.override.convention.TestBean
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NotificationControllerTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var environment: Environment

    @Autowired
    private lateinit var jsonMapper: JsonMapper

    @Autowired
    private lateinit var authTokenCreator: AuthTokenCreator

    @TestBean(methodName = "fixedClock")
    private lateinit var clock: Clock

    private val httpClient = HttpClient.newHttpClient()
    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            jdbc.update("DELETE FROM notification")
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM login_history WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
        }

        context("GET /api/v1/me/notifications") {
            test("본인이 받은 알림을 문자열 ID와 페이지 정보로 받는다") {
                // given
                val memberId = createMember()
                val tripId = createTrip()
                jdbc.update(
                    "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                        "VALUES (?, ?, '민지', 'MEMBER', 'MEMBER', now(), now())",
                    tripId,
                    memberId,
                )
                val settlementId =
                    checkNotNull(
                        jdbc.queryForObject(
                            "INSERT INTO settlement (trip_id, settlement_method, status, created_at, updated_at) " +
                                "VALUES (?, 'SINGLE_CURRENCY', 'IN_PROGRESS', now(), now()) RETURNING id",
                            Long::class.java,
                            tripId,
                        ),
                    )
                // 알림함은 서버의 현재 시각 기준 30일 안의 알림만 보여 주므로 받은 시각을 고정한 현재 시각 기준으로 둡니다.
                val createdAt = NOW.minus(Duration.ofDays(1))
                val notificationId =
                    checkNotNull(
                        jdbc.queryForObject(
                            "INSERT INTO notification (member_id, type, trip_id, settlement_id, created_at) " +
                                "VALUES (?, 'SETTLEMENT_REQUESTED', ?, ?, ?) RETURNING id",
                            Long::class.java,
                            memberId,
                            tripId,
                            settlementId,
                            Timestamp.from(createdAt),
                        ),
                    )
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = get("", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                listOf(
                                    mapOf(
                                        "notificationId" to notificationId.toString(),
                                        "type" to "SETTLEMENT_REQUESTED",
                                        "message" to "[도쿄 여행] 정산이 확정됐어요. 내 정산서를 확인해 주세요.",
                                        "tripId" to tripId.toString(),
                                        "settlementId" to settlementId.toString(),
                                        "expenseId" to null,
                                        "isTripAvailable" to true,
                                        "createdAt" to createdAt.toString(),
                                    ),
                                ),
                            "page" to mapOf("page" to 0, "size" to 20, "totalElements" to 1, "hasNext" to false),
                        )
                }
            }

            test("size가 범위를 벗어나면 400 COMMON_INVALID_REQUEST를 받는다") {
                // given
                val accessToken = authTokenCreator.createMemberTokens(createMember()).accessToken

                // when
                val response = get("?size=101", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 400
                    body(response)["code"] shouldBe "COMMON_INVALID_REQUEST"
                }
            }

            test("Access Token 없이 요청하면 401 COMMON_UNAUTHORIZED를 받는다") {
                // when
                val response = get("", accessToken = null)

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

    private fun createTrip(): Long {
        val key = UUID.randomUUID()
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 4, 'CONFIRMED', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    key.toString().replace("-", "").take(20),
                    key,
                ),
            )
        tripIds.add(id)
        return id
    }

    private fun get(
        query: String,
        accessToken: String?,
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder(URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}$NOTIFICATIONS_PATH$query"))
                .GET()
        accessToken?.let { request.header("Authorization", "Bearer $it") }
        return httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun body(response: HttpResponse<String>): Map<*, *> = jsonMapper.readValue(response.body(), Map::class.java)

    companion object {
        private const val NOTIFICATIONS_PATH = "/api/v1/me/notifications"
        private val NOW: Instant = Instant.parse("2026-12-11T06:00:00Z")

        @JvmStatic
        fun fixedClock(): Clock = Clock.fixed(NOW, ZoneOffset.UTC)
    }
}
