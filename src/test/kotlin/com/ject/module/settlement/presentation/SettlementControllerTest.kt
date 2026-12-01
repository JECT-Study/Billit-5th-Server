package com.ject.module.settlement.presentation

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
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SettlementControllerTest : IntegrationTestSupport() {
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
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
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

        context("POST /api/v1/trips/{tripId}/settlements") {
            test("관리자가 지출 ID를 고르면 201과 DRAFT, 오름차순 지출 ID, 잠금 토큰, null인 정산 방식과 발행 시각을 받는다") {
                // given
                val trip = createTrip()
                val first = insertExpense(trip)
                val second = insertExpense(trip)
                val requestBody = """{"selectionMode": "EXPLICIT", "expenseIds": ["$second", "$first", "$second"]}"""

                // when
                val response = post(trip.tripId, requestBody, accessToken(trip.adminMemberId))

                // then
                val settlement =
                    jdbc.queryForMap(
                        "SELECT id, preparation_lock_token, preparation_lock_expires_at FROM settlement WHERE trip_id = ?",
                        trip.tripId,
                    )
                assertSoftly {
                    response.statusCode() shouldBe 201
                    response.headers().firstValue("Location").orElse(null) shouldBe
                        "/api/v1/trips/${trip.tripId}/settlements/${settlement["id"]}/preparation"
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                mapOf(
                                    "settlementId" to settlement["id"].toString(),
                                    "status" to "DRAFT",
                                    "expenseIds" to listOf(first.toString(), second.toString()),
                                    "settlementMethod" to null,
                                    "lockToken" to settlement["preparation_lock_token"].toString(),
                                    "expiresAt" to (settlement["preparation_lock_expires_at"] as Timestamp).toInstant().toString(),
                                    "createdAt" to null,
                                ),
                        )
                }
            }

            test("전체 선택은 필터 조건과 제외 ID를 받아 기간 안의 지출 중 제외 ID를 뺀 지출로 201을 받는다") {
                // given
                val trip = createTrip()
                val included = insertExpense(trip)
                val excluded = insertExpense(trip)
                val requestBody =
                    """
                    {"selectionMode": "FILTER", "filter": {"fromDate": "2026-11-05", "toDate": "2026-11-05"}, "excludedExpenseIds": ["$excluded"]}
                    """.trimIndent()

                // when
                val response = post(trip.tripId, requestBody, accessToken(trip.adminMemberId))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 201
                    (body(response)["data"] as Map<*, *>)["expenseIds"] shouldBe listOf(included.toString())
                }
            }

            test("선택 방식과 맞지 않거나 형식이 틀린 요청 본문은 400 COMMON_INVALID_REQUEST로 거절하고 정산을 만들지 않는다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpense(trip)
                val requestBodies =
                    mapOf(
                        "선택 방식 없음" to """{"expenseIds": ["$expenseId"]}""",
                        "모르는 선택 방식" to """{"selectionMode": "ALL", "expenseIds": ["$expenseId"]}""",
                        "지출 ID 없음" to """{"selectionMode": "EXPLICIT"}""",
                        "null인 지출 ID 목록" to """{"selectionMode": "EXPLICIT", "expenseIds": null}""",
                        "빈 지출 ID 목록" to """{"selectionMode": "EXPLICIT", "expenseIds": []}""",
                        "목록 안의 null" to """{"selectionMode": "EXPLICIT", "expenseIds": [null]}""",
                        "숫자가 아닌 지출 ID" to """{"selectionMode": "EXPLICIT", "expenseIds": ["expense-a"]}""",
                        "정의하지 않은 필드" to """{"selectionMode": "EXPLICIT", "expenseIds": ["$expenseId"], "memo": "a"}""",
                        "개별 선택에 필터" to """{"selectionMode": "EXPLICIT", "expenseIds": ["$expenseId"], "filter": {}}""",
                        "개별 선택에 제외 ID" to """{"selectionMode": "EXPLICIT", "expenseIds": ["$expenseId"], "excludedExpenseIds": []}""",
                        "전체 선택에 지출 ID" to
                            """{"selectionMode": "FILTER", "filter": {}, "excludedExpenseIds": [], "expenseIds": ["$expenseId"]}""",
                        "전체 선택에 필터 없음" to """{"selectionMode": "FILTER", "excludedExpenseIds": []}""",
                        "전체 선택에 제외 ID 없음" to """{"selectionMode": "FILTER", "filter": {}}""",
                        "null인 결제 날짜" to """{"selectionMode": "FILTER", "filter": {"fromDate": null}, "excludedExpenseIds": []}""",
                        "형식이 틀린 결제 날짜" to """{"selectionMode": "FILTER", "filter": {"fromDate": "2026-11-5"}, "excludedExpenseIds": []}""",
                        "필터의 페이지 조건" to """{"selectionMode": "FILTER", "filter": {"page": 0}, "excludedExpenseIds": []}""",
                        "숫자가 아닌 제외 ID" to """{"selectionMode": "FILTER", "filter": {}, "excludedExpenseIds": ["expense-a"]}""",
                    )

                // when
                val responses =
                    requestBodies.mapValues { (_, requestBody) ->
                        post(trip.tripId, requestBody, accessToken(trip.adminMemberId))
                    }

                // then
                assertSoftly {
                    responses.mapValues { (_, response) -> response.statusCode() to body(response)["code"] } shouldBe
                        requestBodies.mapValues { 400 to "COMMON_INVALID_REQUEST" }
                    jdbc.queryForObject("SELECT count(*) FROM settlement WHERE trip_id = ?", Long::class.java, trip.tripId) shouldBe 0
                }
            }

            test("Access Token이 없으면 401, 관리자가 아니면 403, 수정 중인 지출이 있으면 409 SETTLEMENT_EXPENSE_UNAVAILABLE을 반환한다") {
                // given
                val trip = createTrip()
                val memberId = createMember()
                val memberTripMemberId = addTripMember(trip.tripId, memberId, "지훈", "MEMBER", "MEMBER")
                val lockedExpenseId = insertExpense(trip, editLockOwnerTripMemberId = memberTripMemberId)
                val requestBody = """{"selectionMode": "EXPLICIT", "expenseIds": ["$lockedExpenseId"]}"""

                // when
                val withoutAccessToken = post(trip.tripId, requestBody, token = null)
                val forbidden = post(trip.tripId, requestBody, accessToken(memberId))
                val unavailable = post(trip.tripId, requestBody, accessToken(trip.adminMemberId))

                // then
                assertSoftly {
                    withoutAccessToken.statusCode() shouldBe 401
                    body(withoutAccessToken)["code"] shouldBe "COMMON_UNAUTHORIZED"
                    forbidden.statusCode() shouldBe 403
                    body(forbidden) shouldBe errorBody("COMMON_FORBIDDEN", "요청을 수행할 권한이 없습니다.")
                    unavailable.statusCode() shouldBe 409
                    body(unavailable) shouldBe
                        errorBody("SETTLEMENT_EXPENSE_UNAVAILABLE", "수정 중이거나 다른 정산에 포함된 지출이 있습니다. 지출을 다시 선택해주세요.")
                }
            }
        }

        context("GET /api/v1/trips/{tripId}/settlements/{settlementId}/preparation") {
            test("시작 응답의 Location과 잠금 토큰으로 조회하면 200과 DRAFT, 지출 ID, 만료 시각을 받고 잠금 토큰은 받지 않는다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpense(trip)
                val accessToken = accessToken(trip.adminMemberId)
                val started = post(trip.tripId, """{"selectionMode": "EXPLICIT", "expenseIds": ["$expenseId"]}""", accessToken)
                val startedData = body(started)["data"] as Map<*, *>

                // when
                val response = get(started.headers().firstValue("Location").get(), accessToken, startedData["lockToken"] as String)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                mapOf(
                                    "settlementId" to startedData["settlementId"],
                                    "status" to "DRAFT",
                                    "expenseIds" to listOf(expenseId.toString()),
                                    "settlementMethod" to null,
                                    "expiresAt" to startedData["expiresAt"],
                                    "createdAt" to null,
                                ),
                        )
                }
            }

            test("잠금 토큰이 없거나 UUID 형식이 아니면 400, 다른 토큰이면 409 SETTLEMENT_PREPARATION_INVALID를 반환한다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpense(trip)
                val accessToken = accessToken(trip.adminMemberId)
                val path =
                    post(trip.tripId, """{"selectionMode": "EXPLICIT", "expenseIds": ["$expenseId"]}""", accessToken)
                        .headers()
                        .firstValue("Location")
                        .get()

                // when
                val withoutLockToken = get(path, accessToken, lockToken = null)
                val malformedLockToken = get(path, accessToken, lockToken = "1234")
                val otherLockToken = get(path, accessToken, lockToken = UUID.randomUUID().toString())

                // then
                assertSoftly {
                    withoutLockToken.statusCode() shouldBe 400
                    body(withoutLockToken)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    malformedLockToken.statusCode() shouldBe 400
                    body(malformedLockToken)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    otherLockToken.statusCode() shouldBe 409
                    body(otherLockToken) shouldBe
                        errorBody("SETTLEMENT_PREPARATION_INVALID", "정산 준비 시간이 지났거나 취소된 정산입니다. 정산을 다시 시작해주세요.")
                }
            }
        }
        context("PATCH /api/v1/trips/{tripId}/settlements/{settlementId}/preparation-lock") {
            test("시작 응답의 잠금 토큰으로 연장하면 200과 늦춘 만료 시각을 받는다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpense(trip)
                val accessToken = accessToken(trip.adminMemberId)
                val startedData =
                    body(
                        post(trip.tripId, """{"selectionMode": "EXPLICIT", "expenseIds": ["$expenseId"]}""", accessToken),
                    )["data"] as Map<*, *>
                val path = "/api/v1/trips/${trip.tripId}/settlements/${startedData["settlementId"]}/preparation-lock"
                jdbc.update(
                    "UPDATE settlement SET preparation_lock_expires_at = now() + interval '1 minute' WHERE id = ?",
                    (startedData["settlementId"] as String).toLong(),
                )

                // when
                val response = send("PATCH", path, accessToken, startedData["lockToken"] as String)

                // then
                val expiresAt =
                    jdbc.queryForObject(
                        "SELECT preparation_lock_expires_at FROM settlement WHERE id = ?",
                        Timestamp::class.java,
                        (startedData["settlementId"] as String).toLong(),
                    )
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe mapOf("data" to mapOf("expiresAt" to checkNotNull(expiresAt).toInstant().toString()))
                }
            }

            test("Access Token이 없으면 401, 잠금 토큰이 없거나 UUID 형식이 아니면 400, 다른 토큰이면 409 SETTLEMENT_PREPARATION_INVALID를 반환한다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpense(trip)
                val accessToken = accessToken(trip.adminMemberId)
                val settlementId =
                    (
                        body(
                            post(trip.tripId, """{"selectionMode": "EXPLICIT", "expenseIds": ["$expenseId"]}""", accessToken),
                        )["data"] as Map<*, *>
                    )[
                        "settlementId",
                    ]
                val path = "/api/v1/trips/${trip.tripId}/settlements/$settlementId/preparation-lock"

                // when
                val withoutAccessToken = send("PATCH", path, token = null, lockToken = UUID.randomUUID().toString())
                val withoutLockToken = send("PATCH", path, accessToken, lockToken = null)
                val malformedLockToken = send("PATCH", path, accessToken, lockToken = "1234")
                val otherLockToken = send("PATCH", path, accessToken, lockToken = UUID.randomUUID().toString())

                // then
                assertSoftly {
                    withoutAccessToken.statusCode() shouldBe 401
                    withoutLockToken.statusCode() shouldBe 400
                    body(withoutLockToken)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    malformedLockToken.statusCode() shouldBe 400
                    body(malformedLockToken)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    otherLockToken.statusCode() shouldBe 409
                    body(otherLockToken) shouldBe
                        errorBody("SETTLEMENT_PREPARATION_INVALID", "정산 준비 시간이 지났거나 취소된 정산입니다. 정산을 다시 시작해주세요.")
                }
            }
        }

        context("DELETE /api/v1/trips/{tripId}/settlements/{settlementId}/preparation") {
            test("시작 응답의 잠금 토큰으로 취소하면 204를 받고 지출 점유가 풀리며, 같은 요청을 다시 보내도 204를 받는다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpense(trip)
                val accessToken = accessToken(trip.adminMemberId)
                val started = post(trip.tripId, """{"selectionMode": "EXPLICIT", "expenseIds": ["$expenseId"]}""", accessToken)
                val lockToken = (body(started)["data"] as Map<*, *>)["lockToken"] as String
                val path = started.headers().firstValue("Location").get()

                // when
                val response = send("DELETE", path, accessToken, lockToken)
                val repeated = send("DELETE", path, accessToken, lockToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 204
                    response.body() shouldBe ""
                    repeated.statusCode() shouldBe 204
                    jdbc.queryForObject("SELECT settlement_id FROM expense WHERE id = ?", Long::class.java, expenseId) shouldBe null
                }
            }

            test("Access Token이 없으면 401, 잠금 토큰이 없거나 UUID 형식이 아니면 400, 다른 토큰이면 409 SETTLEMENT_PREPARATION_INVALID를 반환한다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpense(trip)
                val accessToken = accessToken(trip.adminMemberId)
                val path =
                    post(trip.tripId, """{"selectionMode": "EXPLICIT", "expenseIds": ["$expenseId"]}""", accessToken)
                        .headers()
                        .firstValue("Location")
                        .get()

                // when
                val withoutAccessToken = send("DELETE", path, token = null, lockToken = UUID.randomUUID().toString())
                val withoutLockToken = send("DELETE", path, accessToken, lockToken = null)
                val malformedLockToken = send("DELETE", path, accessToken, lockToken = "1234")
                val otherLockToken = send("DELETE", path, accessToken, lockToken = UUID.randomUUID().toString())

                // then
                assertSoftly {
                    withoutAccessToken.statusCode() shouldBe 401
                    withoutLockToken.statusCode() shouldBe 400
                    body(withoutLockToken)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    malformedLockToken.statusCode() shouldBe 400
                    body(malformedLockToken)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    otherLockToken.statusCode() shouldBe 409
                    body(otherLockToken) shouldBe
                        errorBody("SETTLEMENT_PREPARATION_INVALID", "정산 준비 시간이 지났거나 취소된 정산입니다. 정산을 다시 시작해주세요.")
                    (jdbc.queryForObject("SELECT settlement_id FROM expense WHERE id = ?", Long::class.java, expenseId) != null) shouldBe
                        true
                }
            }
        }
    }

    private fun createTrip(): TripFixture {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 3, 'CONFIRMED', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    key.toString().replace("-", "").take(20),
                    key,
                ),
            )
        tripIds.add(tripId)
        val adminMemberId = createMember()
        return TripFixture(
            tripId = tripId,
            adminMemberId = adminMemberId,
            adminId = addTripMember(tripId, adminMemberId, "민지", "ADMIN", "MEMBER"),
        )
    }

    /** [editLockOwnerTripMemberId]가 있으면 1분 뒤 만료되는 그 참여자의 수정 잠금을 함께 넣습니다. */
    private fun insertExpense(
        trip: TripFixture,
        editLockOwnerTripMemberId: Long? = null,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, currency, " +
                    "paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, exchange_rate_source, " +
                    "krw_amount, edit_lock_owner_trip_member_id, edit_lock_token, edit_lock_expires_at, created_at, updated_at) " +
                    "VALUES (?, ?, '식사', 'EQUAL', 12000, 0, 12000, 'KRW', '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', 12000, ?, ?, ?, " +
                    "now(), now()) RETURNING id",
                Long::class.java,
                trip.tripId,
                UUID.randomUUID(),
                trip.adminId,
                trip.adminId,
                editLockOwnerTripMemberId,
                editLockOwnerTripMemberId?.let { UUID.randomUUID() },
                editLockOwnerTripMemberId?.let { Timestamp.from(Instant.now().plusSeconds(60)) },
            ),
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

    private fun addTripMember(
        tripId: Long,
        memberId: Long?,
        tripNickname: String,
        role: String,
        status: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?::trip_member_role, ?::trip_member_status, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                memberId,
                tripNickname,
                role,
                status,
            ),
        )

    private fun accessToken(memberId: Long): String = authTokenCreator.createMemberTokens(memberId).accessToken

    private fun post(
        tripId: Long,
        requestBody: String,
        token: String?,
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder(
                    URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}/api/v1/trips/$tripId/settlements"),
                ).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
        if (token != null) {
            request.header("Authorization", "Bearer $token")
        }
        return httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun get(
        path: String,
        token: String,
        lockToken: String?,
    ): HttpResponse<String> = send("GET", path, token, lockToken)

    /** 본문 없이 [method]로 요청합니다. */
    private fun send(
        method: String,
        path: String,
        token: String?,
        lockToken: String?,
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder(URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}$path"))
                .method(method, HttpRequest.BodyPublishers.noBody())
        if (token != null) {
            request.header("Authorization", "Bearer $token")
        }
        if (lockToken != null) {
            request.header("X-Lock-Token", lockToken)
        }
        return httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun body(response: HttpResponse<String>): Map<*, *> = jsonMapper.readValue(response.body(), Map::class.java)

    private fun errorBody(
        code: String,
        message: String,
    ): Map<String, Any?> = mapOf("code" to code, "message" to message, "errors" to null)

    private data class TripFixture(
        val tripId: Long,
        val adminMemberId: Long,
        val adminId: Long,
    )
}
