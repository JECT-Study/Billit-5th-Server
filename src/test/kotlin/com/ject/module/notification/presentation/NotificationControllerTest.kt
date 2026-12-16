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
                                        "isRead" to false,
                                        "createdAt" to createdAt.toString(),
                                    ),
                                ),
                            "page" to mapOf("page" to 0, "size" to 20, "totalElements" to 1, "hasNext" to false),
                        )
                }
            }

            test("마케팅 수신 동의 알림은 여행이 없어 tripId가 null이고 여행을 열 수 없다고 받는다") {
                // given
                val memberId = createMember()
                val createdAt = NOW.minus(Duration.ofDays(1))
                val notificationId =
                    checkNotNull(
                        jdbc.queryForObject(
                            "INSERT INTO notification (member_id, type, created_at) VALUES (?, 'MARKETING_AGREED', ?) RETURNING id",
                            Long::class.java,
                            memberId,
                            Timestamp.from(createdAt),
                        ),
                    )
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = get("", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response)["data"] shouldBe
                        listOf(
                            mapOf(
                                "notificationId" to notificationId.toString(),
                                "type" to "MARKETING_AGREED",
                                "message" to "광고성 정보 수신 동의가 처리됐어요.",
                                "tripId" to null,
                                "settlementId" to null,
                                "expenseId" to null,
                                "isTripAvailable" to false,
                                "isRead" to false,
                                "createdAt" to createdAt.toString(),
                            ),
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

        context("읽음과 안 읽은 알림 개수") {
            test("알림 하나를 읽으면 그 알림만 읽음이 되고 안 읽은 개수가 줄며, 다시 읽어도 읽은 시각은 그대로다") {
                // given
                val inbox = createInbox()
                val accessToken = authTokenCreator.createMemberTokens(inbox.memberId).accessToken

                // when
                val first = post("/${inbox.notificationIds[0]}/read", accessToken)
                val readAt = readAt(inbox.notificationIds[0])
                val again = post("/${inbox.notificationIds[0]}/read", accessToken)

                // then
                assertSoftly {
                    first.statusCode() shouldBe 204
                    again.statusCode() shouldBe 204
                    readAt(inbox.notificationIds[0]) shouldBe readAt
                    readAt(inbox.notificationIds[1]) shouldBe null
                    body(get("/unread-count", accessToken)) shouldBe mapOf("data" to mapOf("unreadCount" to 1))
                    (body(get("", accessToken))["data"] as List<*>).map { (it as Map<*, *>)["isRead"] } shouldBe listOf(false, true)
                }
            }

            test("다른 회원의 알림, 없는 알림과 30일이 지난 알림을 읽으려 하면 404 COMMON_NOT_FOUND를 받고 알림은 바뀌지 않는다") {
                // given
                val inbox = createInbox()
                val otherAccessToken = authTokenCreator.createMemberTokens(createMember()).accessToken
                val myAccessToken = authTokenCreator.createMemberTokens(inbox.memberId).accessToken
                jdbc.update(
                    "UPDATE notification SET created_at = ? WHERE id = ?",
                    Timestamp.from(NOW.minus(Duration.ofDays(31))),
                    inbox.notificationIds[1],
                )

                // when
                val others = post("/${inbox.notificationIds[0]}/read", otherAccessToken)
                val missing = post("/999999999/read", myAccessToken)
                val expired = post("/${inbox.notificationIds[1]}/read", myAccessToken)

                // then
                assertSoftly {
                    listOf(others, missing, expired).map { it.statusCode() } shouldBe listOf(404, 404, 404)
                    body(others)["code"] shouldBe "COMMON_NOT_FOUND"
                    readAt(inbox.notificationIds[0]) shouldBe null
                    readAt(inbox.notificationIds[1]) shouldBe null
                    // 30일이 지난 알림은 개수에서도 뺍니다.
                    body(get("/unread-count", myAccessToken)) shouldBe mapOf("data" to mapOf("unreadCount" to 1))
                }
            }

            test("모두 읽음은 그때까지 받은 본인의 30일 안 알림만 읽음으로 바꾸고, 그 뒤에 받은 알림은 읽지 않은 알림으로 남는다") {
                // given
                val inbox = createInbox()
                val other = createInbox()
                val expired = insertNotification(inbox.memberId, inbox.tripId, inbox.settlementId, Duration.ofDays(31))
                val accessToken = authTokenCreator.createMemberTokens(inbox.memberId).accessToken

                // when
                val response = post("/read", accessToken)
                val later = insertNotification(inbox.memberId, inbox.tripId, inbox.settlementId, Duration.ZERO)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 204
                    inbox.notificationIds.map { readAt(it) != null } shouldBe listOf(true, true)
                    readAt(later) shouldBe null
                    readAt(expired) shouldBe null
                    other.notificationIds.map { readAt(it) } shouldBe listOf(null, null)
                    body(get("/unread-count", accessToken)) shouldBe mapOf("data" to mapOf("unreadCount" to 1))
                }
            }
        }
    }

    /** 회원 한 명과 그 회원이 받은 정산 요청 알림 두 건입니다. [Inbox.notificationIds]는 받은 순서입니다. */
    private fun createInbox(): Inbox {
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
        val first = insertNotification(memberId, tripId, settlementId, Duration.ofDays(2))
        val second = insertNotification(memberId, tripId, settlementId, Duration.ofDays(1))
        return Inbox(memberId, tripId, settlementId, listOf(first, second))
    }

    private fun insertNotification(
        memberId: Long,
        tripId: Long,
        settlementId: Long,
        receivedAgo: Duration,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO notification (member_id, type, trip_id, settlement_id, created_at) " +
                    "VALUES (?, 'SETTLEMENT_REQUESTED', ?, ?, ?) RETURNING id",
                Long::class.java,
                memberId,
                tripId,
                settlementId,
                Timestamp.from(NOW.minus(receivedAgo)),
            ),
        )

    private fun readAt(notificationId: Long): Any? =
        jdbc.queryForObject("SELECT read_at FROM notification WHERE id = ?", Any::class.java, notificationId)

    private fun post(
        path: String,
        accessToken: String,
    ): HttpResponse<String> =
        httpClient.send(
            HttpRequest
                .newBuilder(URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}$NOTIFICATIONS_PATH$path"))
                .header("Authorization", "Bearer $accessToken")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    private data class Inbox(
        val memberId: Long,
        val tripId: Long,
        val settlementId: Long,
        val notificationIds: List<Long>,
    )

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
