package com.ject.module.expense.presentation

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
import java.util.UUID

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MyExpenseDraftControllerTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var environment: Environment

    @Autowired
    private lateinit var jsonMapper: JsonMapper

    @Autowired
    private lateinit var authTokenCreator: AuthTokenCreator

    private val httpClient = HttpClient.newHttpClient()
    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM expense_draft WHERE trip_id = ?", id)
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

        context("GET /api/v1/me/expense-drafts") {
            test("참여 중인 여러 여행의 본인 지출 임시저장본을 최근에 만든 여행부터 ExpenseDraftSummary 목록과 page로 받는다") {
                // given
                val memberId = createMember()
                val olderTripId = createTrip("도쿄 우정 여행", createdAt = "2026-10-01T00:00:00Z", memberId)
                val newerTripId = createTrip("제주 가족 여행", createdAt = "2026-10-20T00:00:00Z", memberId)
                val olderTripDraftId =
                    createDraft(olderTripId, memberId, """{"name": "식사", "currency": "USD", "amount": "88.00"}""", "2026-11-12T09:30:00Z")
                val newerTripDraftId =
                    createDraft(newerTripId, memberId, """{"name": "렌터카", "currency": "KRW"}""", "2026-11-05T03:00:00Z")

                // when
                val response = get("/api/v1/me/expense-drafts?page=0&size=20", accessToken(memberId))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                listOf(
                                    mapOf(
                                        "expenseDraftId" to newerTripDraftId.toString(),
                                        "tripId" to newerTripId.toString(),
                                        "tripName" to "제주 가족 여행",
                                        "name" to "렌터카",
                                        "amount" to null,
                                        "currency" to "KRW",
                                        "savedAt" to "2026-11-05T03:00:00Z",
                                    ),
                                    mapOf(
                                        "expenseDraftId" to olderTripDraftId.toString(),
                                        "tripId" to olderTripId.toString(),
                                        "tripName" to "도쿄 우정 여행",
                                        "name" to "식사",
                                        "amount" to "88.00",
                                        "currency" to "USD",
                                        "savedAt" to "2026-11-12T09:30:00Z",
                                    ),
                                ),
                            "page" to mapOf("page" to 0, "size" to 20, "totalElements" to 2, "hasNext" to false),
                        )
                }
            }

            test("page나 size가 정수가 아니거나 범위를 벗어나면 400, Access Token 없이 요청하면 401을 반환한다") {
                // given
                val accessToken = accessToken(createMember())

                // when
                val invalidPages =
                    listOf("page=-1", "size=0", "size=101", "page=first").associateWith {
                        get("/api/v1/me/expense-drafts?$it", accessToken)
                    }
                val unauthorized = get("/api/v1/me/expense-drafts", null)

                // then
                assertSoftly {
                    invalidPages.mapValues { it.value.statusCode() } shouldBe invalidPages.mapValues { 400 }
                    body(invalidPages.getValue("page=first")) shouldBe
                        mapOf(
                            "code" to "COMMON_INVALID_REQUEST",
                            "message" to "요청이 올바르지 않습니다.",
                            "errors" to listOf(mapOf("field" to "page", "reason" to "허용되지 않는 값입니다.")),
                        )
                    unauthorized.statusCode() shouldBe 401
                }
            }
        }
    }

    /** [memberId]가 관리자로 참여한 확정 여행을 [createdAt]에 만든 것으로 저장합니다. */
    private fun createTrip(
        name: String,
        createdAt: String,
        memberId: Long,
    ): Long {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES (?, '2026-11-05', '2026-11-07', 'JP', 'JPY', 3, 'CONFIRMED'::trip_status, ?, ?, " +
                        "?::timestamptz, ?::timestamptz) RETURNING id",
                    Long::class.java,
                    name,
                    key.toString().replace("-", "").take(20),
                    key,
                    createdAt,
                    createdAt,
                ),
            )
        tripIds.add(tripId)
        jdbc.update(
            "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                "VALUES (?, ?, '민지', 'ADMIN'::trip_member_role, 'MEMBER'::trip_member_status, now(), now())",
            tripId,
            memberId,
        )
        return tripId
    }

    /** 지출 임시저장본 생성 API로 저장하고 마지막 임시 저장 시각을 [savedAt]으로 맞춥니다. */
    private fun createDraft(
        tripId: Long,
        memberId: Long,
        requestBody: String,
        savedAt: String,
    ): Long {
        val response =
            httpClient.send(
                HttpRequest
                    .newBuilder(uri("/api/v1/trips/$tripId/expense-drafts"))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer ${accessToken(memberId)}")
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )
        check(response.statusCode() == 201) { response.body() }
        val expenseDraftId = ((body(response)["data"] as Map<*, *>)["expenseDraftId"] as String).toLong()
        jdbc.update("UPDATE expense_draft SET updated_at = ?::timestamptz WHERE id = ?", savedAt, expenseDraftId)
        return expenseDraftId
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

    private fun accessToken(memberId: Long): String = authTokenCreator.createMemberTokens(memberId).accessToken

    private fun uri(path: String): URI = URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}$path")

    private fun get(
        path: String,
        token: String?,
    ): HttpResponse<String> {
        val request = HttpRequest.newBuilder(uri(path)).GET()
        if (token != null) {
            request.header("Authorization", "Bearer $token")
        }
        return httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun body(response: HttpResponse<String>): Map<*, *> = jsonMapper.readValue(response.body(), Map::class.java)
}
