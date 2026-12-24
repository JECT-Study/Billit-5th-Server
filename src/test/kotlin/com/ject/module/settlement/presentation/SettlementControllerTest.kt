package com.ject.module.settlement.presentation

import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.module.settlement.domain.SettlementBalance
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementTotal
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
    private lateinit var settlementRepository: SettlementRepository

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
            deleteNotificationsAfterAsyncEvents()
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM transfer WHERE trip_id = ?", id)
                jdbc.update(
                    "DELETE FROM settlement_expense_share WHERE settlement_expense_id IN (SELECT id FROM settlement_expense WHERE trip_id = ?)",
                    id,
                )
                jdbc.update("DELETE FROM settlement_expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense_share_amount WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM settlement_total WHERE settlement_id IN (SELECT id FROM settlement WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM settlement_balance WHERE settlement_id IN (SELECT id FROM settlement WHERE trip_id = ?)", id)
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
                val requestBody = """{"expenseIds": ["$second", "$first", "$second"]}"""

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

            test("지출 ID 목록이 없거나 비어 있거나 형식이 틀리거나 정의하지 않은 필드가 있는 요청 본문은 400 COMMON_INVALID_REQUEST로 거절하고 정산을 만들지 않는다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpense(trip)
                val requestBodies =
                    mapOf(
                        "지출 ID 없음" to """{}""",
                        "null인 지출 ID 목록" to """{"expenseIds": null}""",
                        "빈 지출 ID 목록" to """{"expenseIds": []}""",
                        "목록 안의 null" to """{"expenseIds": [null]}""",
                        "숫자가 아닌 지출 ID" to """{"expenseIds": ["expense-a"]}""",
                        "정의하지 않은 필드" to """{"expenseIds": ["$expenseId"], "memo": "a"}""",
                        "없앤 선택 방식" to """{"selectionMode": "EXPLICIT", "expenseIds": ["$expenseId"]}""",
                        "없앤 전체 선택" to """{"selectionMode": "FILTER", "filter": {}, "excludedExpenseIds": []}""",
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
                val requestBody = """{"expenseIds": ["$lockedExpenseId"]}"""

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
                        mapOf(
                            "code" to "SETTLEMENT_EXPENSE_UNAVAILABLE",
                            "message" to "수정 중이거나 다른 정산에 포함된 지출이 있습니다. 지출을 다시 선택해주세요.",
                            "errors" to listOf(mapOf("field" to "expenseIds[0]", "reason" to "수정 중인 지출입니다.")),
                        )
                }
            }
        }

        context("GET /api/v1/trips/{tripId}/settlements/{settlementId}/preparation") {
            test("시작 응답의 Location과 잠금 토큰으로 조회하면 200과 DRAFT, 지출 ID, 만료 시각을 받고 잠금 토큰은 받지 않는다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpense(trip)
                val accessToken = accessToken(trip.adminMemberId)
                val started = post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken)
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

            test("정산 미리보기를 한 뒤 조회하면 마지막 미리보기에서 고른 정산 방식을 받는다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpenseWithShares(trip, "KRW", 12000, 12000, trip.adminId, listOf(Share(trip.adminId, 12000, 12000)))
                val accessToken = accessToken(trip.adminMemberId)
                val started = post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken)
                val lockToken = (body(started)["data"] as Map<*, *>)["lockToken"] as String
                val path = started.headers().firstValue("Location").get()
                val previewPath = path.removeSuffix("/preparation") + "/previews"

                // when
                postJson(previewPath, """{"settlementMethod": "BY_CURRENCY"}""", accessToken, lockToken)
                val afterByCurrency = get(path, accessToken, lockToken)
                postJson(previewPath, """{"settlementMethod": "KRW_UNIFIED"}""", accessToken, lockToken)
                val afterKrwUnified = get(path, accessToken, lockToken)

                // then
                assertSoftly {
                    afterByCurrency.statusCode() shouldBe 200
                    (body(afterByCurrency)["data"] as Map<*, *>)["settlementMethod"] shouldBe "BY_CURRENCY"
                    afterKrwUnified.statusCode() shouldBe 200
                    (body(afterKrwUnified)["data"] as Map<*, *>)["settlementMethod"] shouldBe "KRW_UNIFIED"
                }
            }

            test("잠금 토큰이 없거나 UUID 형식이 아니면 400, 다른 토큰이면 409 SETTLEMENT_PREPARATION_INVALID를 반환한다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpense(trip)
                val accessToken = accessToken(trip.adminMemberId)
                val path =
                    post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken)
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
                        post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken),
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
                            post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken),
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
                val started = post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken)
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
                    post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken)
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

        context("POST /api/v1/trips/{tripId}/settlements/{settlementId}/previews") {
            test(
                "원화 통합으로 미리보면 200과 문자열 ID, 소수점 2자리 금액, 잔액마다 결제 통화별 부담액과 대상 지출 전체의 지출별 부담액을 받고, 부담하지 않은 결제자의 결제 통화별 부담액은 빈 배열, 지출별 부담액은 0.00이다",
            ) {
                // given
                val trip = createTrip()
                val friendId = addTripMember(trip.tripId, createMember(), "지훈", "MEMBER", "MEMBER")
                val guestId = addTripMember(trip.tripId, null, "서연", "MEMBER", "GUEST")
                // 원화 12,000원: 관리자가 결제만 하고 다른 두 참여자가 6,000원씩 부담
                val krwExpenseId =
                    insertExpenseWithShares(
                        trip,
                        currency = "KRW",
                        amount = 12000,
                        krwAmount = 12000,
                        payerTripMemberId = trip.adminId,
                        shares = listOf(Share(friendId, 6000, 6000), Share(guestId, 6000, 6000)),
                    )
                // 20.50달러(28,700원): 지훈이 결제하고 관리자를 뺀 두 참여자가 10.25달러(14,350원)씩 부담
                val usdExpenseId =
                    insertExpenseWithShares(
                        trip,
                        currency = "USD",
                        amount = 2050,
                        krwAmount = 28700,
                        payerTripMemberId = friendId,
                        shares = listOf(Share(friendId, 1025, 14350), Share(guestId, 1025, 14350)),
                    )
                val accessToken = accessToken(trip.adminMemberId)
                val started =
                    post(trip.tripId, """{"expenseIds": ["$krwExpenseId", "$usdExpenseId"]}""", accessToken)
                val startedData = body(started)["data"] as Map<*, *>
                val previewPath =
                    started
                        .headers()
                        .firstValue("Location")
                        .get()
                        .removeSuffix("/preparation") + "/previews"

                // when
                val response =
                    postJson(previewPath, """{"settlementMethod": "KRW_UNIFIED"}""", accessToken, startedData["lockToken"] as String)

                // then
                val shareDetails =
                    listOf(
                        mapOf("currency" to "KRW", "shareAmount" to "6000.00", "shareAmountKrw" to "6000.00"),
                        mapOf("currency" to "USD", "shareAmount" to "10.25", "shareAmountKrw" to "14350.00"),
                    )
                val adminExpenses =
                    listOf(
                        previewExpense(
                            krwExpenseId,
                            "KRW",
                            shareAmount = "0.00",
                            shareAmountKrw = "0.00",
                            payerTripMemberId = trip.adminId,
                        ),
                        previewExpense(usdExpenseId, "USD", shareAmount = "0.00", shareAmountKrw = "0.00", payerTripMemberId = friendId),
                    )
                val sharedExpenses =
                    listOf(
                        previewExpense(
                            krwExpenseId,
                            "KRW",
                            shareAmount = "6000.00",
                            shareAmountKrw = "6000.00",
                            payerTripMemberId = trip.adminId,
                        ),
                        previewExpense(
                            usdExpenseId,
                            "USD",
                            shareAmount = "10.25",
                            shareAmountKrw = "14350.00",
                            payerTripMemberId = friendId,
                        ),
                    )
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                mapOf(
                                    "settlementId" to startedData["settlementId"],
                                    "settlementMethod" to "KRW_UNIFIED",
                                    "expenseCount" to 2,
                                    "totals" to
                                        listOf(
                                            mapOf(
                                                "currency" to "KRW",
                                                "amount" to "40700.00",
                                                "expenseCount" to 2,
                                                "amountKrw" to "40700.00",
                                            ),
                                        ),
                                    "balances" to
                                        listOf(
                                            mapOf(
                                                "tripMemberId" to trip.adminId.toString(),
                                                "currency" to "KRW",
                                                "paidAmount" to "12000.00",
                                                "shareAmount" to "0.00",
                                                "balance" to "12000.00",
                                                "shareDetails" to emptyList<Any>(),
                                                "expenses" to adminExpenses,
                                            ),
                                            mapOf(
                                                "tripMemberId" to friendId.toString(),
                                                "currency" to "KRW",
                                                "paidAmount" to "28700.00",
                                                "shareAmount" to "20350.00",
                                                "balance" to "8350.00",
                                                "shareDetails" to shareDetails,
                                                "expenses" to sharedExpenses,
                                            ),
                                            mapOf(
                                                "tripMemberId" to guestId.toString(),
                                                "currency" to "KRW",
                                                "paidAmount" to "0.00",
                                                "shareAmount" to "20350.00",
                                                "balance" to "-20350.00",
                                                "shareDetails" to shareDetails,
                                                "expenses" to sharedExpenses,
                                            ),
                                        ),
                                    "transfers" to
                                        listOf(
                                            mapOf(
                                                "senderTripMemberId" to guestId.toString(),
                                                "receiverTripMemberId" to trip.adminId.toString(),
                                                "currency" to "KRW",
                                                "amount" to "12000.00",
                                            ),
                                            mapOf(
                                                "senderTripMemberId" to guestId.toString(),
                                                "receiverTripMemberId" to friendId.toString(),
                                                "currency" to "KRW",
                                                "amount" to "8350.00",
                                            ),
                                        ),
                                ),
                        )
                }
            }

            test("통화별로 미리보면 200과 통화마다 따로 계산한 총액, 잔액과 송금 관계를 받고, 잔액에는 결제 통화별 부담액 필드가 없으며 잔액의 통화와 관계없이 대상 지출 전체의 지출별 부담액을 받는다") {
                // given
                val trip = createTrip()
                val friendId = addTripMember(trip.tripId, createMember(), "지훈", "MEMBER", "MEMBER")
                val guestId = addTripMember(trip.tripId, null, "서연", "MEMBER", "GUEST")
                // 원화 12,000원: 관리자가 결제만 하고 다른 두 참여자가 6,000원씩 부담
                val krwExpenseId =
                    insertExpenseWithShares(
                        trip,
                        currency = "KRW",
                        amount = 12000,
                        krwAmount = 12000,
                        payerTripMemberId = trip.adminId,
                        shares = listOf(Share(friendId, 6000, 6000), Share(guestId, 6000, 6000)),
                    )
                // 20.50달러(28,700원): 지훈이 결제하고 관리자를 뺀 두 참여자가 10.25달러(14,350원)씩 부담
                val usdExpenseId =
                    insertExpenseWithShares(
                        trip,
                        currency = "USD",
                        amount = 2050,
                        krwAmount = 28700,
                        payerTripMemberId = friendId,
                        shares = listOf(Share(friendId, 1025, 14350), Share(guestId, 1025, 14350)),
                    )
                val accessToken = accessToken(trip.adminMemberId)
                val started =
                    post(trip.tripId, """{"expenseIds": ["$krwExpenseId", "$usdExpenseId"]}""", accessToken)
                val startedData = body(started)["data"] as Map<*, *>
                val previewPath =
                    started
                        .headers()
                        .firstValue("Location")
                        .get()
                        .removeSuffix("/preparation") + "/previews"

                // when
                val response =
                    postJson(previewPath, """{"settlementMethod": "BY_CURRENCY"}""", accessToken, startedData["lockToken"] as String)

                // then
                val adminId = trip.adminId.toString()
                val adminExpenses =
                    listOf(
                        previewExpense(
                            krwExpenseId,
                            "KRW",
                            shareAmount = "0.00",
                            shareAmountKrw = "0.00",
                            payerTripMemberId = trip.adminId,
                        ),
                        previewExpense(usdExpenseId, "USD", shareAmount = "0.00", shareAmountKrw = "0.00", payerTripMemberId = friendId),
                    )
                val sharedExpenses =
                    listOf(
                        previewExpense(
                            krwExpenseId,
                            "KRW",
                            shareAmount = "6000.00",
                            shareAmountKrw = "6000.00",
                            payerTripMemberId = trip.adminId,
                        ),
                        previewExpense(
                            usdExpenseId,
                            "USD",
                            shareAmount = "10.25",
                            shareAmountKrw = "14350.00",
                            payerTripMemberId = friendId,
                        ),
                    )
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                mapOf(
                                    "settlementId" to startedData["settlementId"],
                                    "settlementMethod" to "BY_CURRENCY",
                                    "expenseCount" to 2,
                                    "totals" to
                                        listOf(
                                            mapOf(
                                                "currency" to "KRW",
                                                "amount" to "12000.00",
                                                "expenseCount" to 1,
                                                "amountKrw" to "12000.00",
                                            ),
                                            mapOf("currency" to "USD", "amount" to "20.50", "expenseCount" to 1, "amountKrw" to "28700.00"),
                                        ),
                                    "balances" to
                                        listOf(
                                            balance(adminId, "KRW", paidAmount = "12000.00", shareAmount = "0.00", balance = "12000.00") +
                                                ("expenses" to adminExpenses),
                                            balance(
                                                "$friendId",
                                                "KRW",
                                                paidAmount = "0.00",
                                                shareAmount = "6000.00",
                                                balance = "-6000.00",
                                            ) +
                                                ("expenses" to sharedExpenses),
                                            balance("$friendId", "USD", paidAmount = "20.50", shareAmount = "10.25", balance = "10.25") +
                                                ("expenses" to sharedExpenses),
                                            balance("$guestId", "KRW", paidAmount = "0.00", shareAmount = "6000.00", balance = "-6000.00") +
                                                ("expenses" to sharedExpenses),
                                            balance("$guestId", "USD", paidAmount = "0.00", shareAmount = "10.25", balance = "-10.25") +
                                                ("expenses" to sharedExpenses),
                                        ),
                                    "transfers" to
                                        listOf(
                                            mapOf(
                                                "senderTripMemberId" to "$friendId",
                                                "receiverTripMemberId" to adminId,
                                                "currency" to "KRW",
                                                "amount" to "6000.00",
                                            ),
                                            mapOf(
                                                "senderTripMemberId" to "$guestId",
                                                "receiverTripMemberId" to adminId,
                                                "currency" to "KRW",
                                                "amount" to "6000.00",
                                            ),
                                            mapOf(
                                                "senderTripMemberId" to "$guestId",
                                                "receiverTripMemberId" to "$friendId",
                                                "currency" to "USD",
                                                "amount" to "10.25",
                                            ),
                                        ),
                                ),
                        )
                }
            }

            test("정산 방식이 없거나 null이거나 허용하지 않는 값이거나 정의하지 않은 필드를 보내면 400 COMMON_INVALID_REQUEST로 거절하고 정산 방식을 저장하지 않는다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpenseWithShares(trip, "KRW", 12000, 12000, trip.adminId, listOf(Share(trip.adminId, 12000, 12000)))
                val accessToken = accessToken(trip.adminMemberId)
                val started = post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken)
                val lockToken = (body(started)["data"] as Map<*, *>)["lockToken"] as String
                val previewPath =
                    started
                        .headers()
                        .firstValue("Location")
                        .get()
                        .removeSuffix("/preparation") + "/previews"
                val requestBodies =
                    mapOf(
                        "본문 없음" to "",
                        "정산 방식 없음" to """{}""",
                        "정산 방식이 null" to """{"settlementMethod": null}""",
                        "DB에 저장하는 이름" to """{"settlementMethod": "SINGLE_CURRENCY"}""",
                        "소문자" to """{"settlementMethod": "krw_unified"}""",
                        "숫자" to """{"settlementMethod": 0}""",
                        "정의하지 않은 필드" to """{"settlementMethod": "KRW_UNIFIED", "expenseIds": ["$expenseId"]}""",
                    )

                // when
                val responses = requestBodies.mapValues { (_, requestBody) -> postJson(previewPath, requestBody, accessToken, lockToken) }

                // then
                assertSoftly {
                    responses.mapValues { (_, response) -> response.statusCode() } shouldBe requestBodies.mapValues { 400 }
                    responses.mapValues { (_, response) -> body(response)["code"] } shouldBe
                        requestBodies.mapValues { "COMMON_INVALID_REQUEST" }
                    jdbc.queryForObject(
                        "SELECT settlement_method::text FROM settlement WHERE trip_id = ?",
                        String::class.java,
                        trip.tripId,
                    ) shouldBe null
                }
            }

            test("Access Token이 없으면 401, 잠금 토큰이 없거나 UUID 형식이 아니면 400, 다른 토큰이면 409 SETTLEMENT_PREPARATION_INVALID를 반환한다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpenseWithShares(trip, "KRW", 12000, 12000, trip.adminId, listOf(Share(trip.adminId, 12000, 12000)))
                val accessToken = accessToken(trip.adminMemberId)
                val previewPath =
                    post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken)
                        .headers()
                        .firstValue("Location")
                        .get()
                        .removeSuffix("/preparation") + "/previews"
                val requestBody = """{"settlementMethod": "KRW_UNIFIED"}"""

                // when
                val withoutAccessToken = postJson(previewPath, requestBody, token = null, lockToken = UUID.randomUUID().toString())
                val withoutLockToken = postJson(previewPath, requestBody, accessToken, lockToken = null)
                val malformedLockToken = postJson(previewPath, requestBody, accessToken, lockToken = "1234")
                val otherLockToken = postJson(previewPath, requestBody, accessToken, lockToken = UUID.randomUUID().toString())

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
                    jdbc.queryForObject(
                        "SELECT settlement_method::text FROM settlement WHERE trip_id = ?",
                        String::class.java,
                        trip.tripId,
                    ) shouldBe null
                }
            }
        }

        context("POST /api/v1/trips/{tripId}/settlements/{settlementId}/confirm") {
            test("원화 통합으로 미리본 뒤 확정하면 200과 IN_PROGRESS, 문자열 ID, 소수점 2자리 금액의 총액과 송금 관계, 저장한 발행 시각을 받고 수령 확인 시각은 null이다") {
                // given
                val trip = createTrip()
                val friendId = addTripMember(trip.tripId, createMember(), "지훈", "MEMBER", "MEMBER")
                val guestId = addTripMember(trip.tripId, null, "서연", "MEMBER", "GUEST")
                // 원화 12,000원: 관리자가 결제만 하고 다른 두 참여자가 6,000원씩 부담
                val krwExpenseId =
                    insertExpenseWithShares(
                        trip,
                        currency = "KRW",
                        amount = 12000,
                        krwAmount = 12000,
                        payerTripMemberId = trip.adminId,
                        shares = listOf(Share(friendId, 6000, 6000), Share(guestId, 6000, 6000)),
                    )
                // 20.50달러(28,700원): 지훈이 결제하고 관리자를 뺀 두 참여자가 10.25달러(14,350원)씩 부담
                val usdExpenseId =
                    insertExpenseWithShares(
                        trip,
                        currency = "USD",
                        amount = 2050,
                        krwAmount = 28700,
                        payerTripMemberId = friendId,
                        shares = listOf(Share(friendId, 1025, 14350), Share(guestId, 1025, 14350)),
                    )
                val accessToken = accessToken(trip.adminMemberId)
                val started =
                    post(trip.tripId, """{"expenseIds": ["$krwExpenseId", "$usdExpenseId"]}""", accessToken)
                val startedData = body(started)["data"] as Map<*, *>
                val lockToken = startedData["lockToken"] as String
                val settlementPath =
                    started
                        .headers()
                        .firstValue("Location")
                        .get()
                        .removeSuffix("/preparation")
                postJson("$settlementPath/previews", """{"settlementMethod": "KRW_UNIFIED"}""", accessToken, lockToken)

                // when
                val response = postJson("$settlementPath/confirm", """{"settlementMethod": "KRW_UNIFIED"}""", accessToken, lockToken)

                // then
                val transferIds = findTransferIds(trip.tripId)
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                mapOf(
                                    "settlementId" to startedData["settlementId"],
                                    "tripId" to trip.tripId.toString(),
                                    "status" to "IN_PROGRESS",
                                    "settlementMethod" to "KRW_UNIFIED",
                                    "expenseCount" to 2,
                                    "createdAt" to findSettlementCreatedAt(trip.tripId).toString(),
                                    "totals" to listOf(mapOf("currency" to "KRW", "amount" to "40700.00")),
                                    "hasDeletedRecords" to false,
                                    "tripMemberIds" to listOf(trip.adminId.toString(), friendId.toString(), guestId.toString()),
                                    "transfers" to
                                        listOf(
                                            mapOf(
                                                "transferId" to transferIds[0],
                                                "senderTripMemberId" to guestId.toString(),
                                                "receiverTripMemberId" to trip.adminId.toString(),
                                                "currency" to "KRW",
                                                "amount" to "12000.00",
                                                "receivedAt" to null,
                                                "isReceivable" to true,
                                            ),
                                            mapOf(
                                                "transferId" to transferIds[1],
                                                "senderTripMemberId" to guestId.toString(),
                                                "receiverTripMemberId" to friendId.toString(),
                                                "currency" to "KRW",
                                                "amount" to "8350.00",
                                                "receivedAt" to null,
                                                "isReceivable" to true,
                                            ),
                                        ),
                                ),
                        )
                }
            }

            test("통화별로 미리본 뒤 확정하면 200과 통화마다 따로 계산한 총액과 송금 관계를 받고, 수령인이 여행을 나간 송금 관계는 isReceivable이 false다") {
                // given
                val trip = createTrip()
                val friendId = addTripMember(trip.tripId, createMember(), "지훈", "MEMBER", "MEMBER")
                val guestId = addTripMember(trip.tripId, null, "서연", "MEMBER", "GUEST")
                // 원화 12,000원: 관리자가 결제만 하고 다른 두 참여자가 6,000원씩 부담
                val krwExpenseId =
                    insertExpenseWithShares(
                        trip,
                        currency = "KRW",
                        amount = 12000,
                        krwAmount = 12000,
                        payerTripMemberId = trip.adminId,
                        shares = listOf(Share(friendId, 6000, 6000), Share(guestId, 6000, 6000)),
                    )
                // 20.50달러(28,700원): 지훈이 결제하고 관리자를 뺀 두 참여자가 10.25달러(14,350원)씩 부담
                val usdExpenseId =
                    insertExpenseWithShares(
                        trip,
                        currency = "USD",
                        amount = 2050,
                        krwAmount = 28700,
                        payerTripMemberId = friendId,
                        shares = listOf(Share(friendId, 1025, 14350), Share(guestId, 1025, 14350)),
                    )
                val accessToken = accessToken(trip.adminMemberId)
                val started =
                    post(trip.tripId, """{"expenseIds": ["$krwExpenseId", "$usdExpenseId"]}""", accessToken)
                val startedData = body(started)["data"] as Map<*, *>
                val lockToken = startedData["lockToken"] as String
                val settlementPath =
                    started
                        .headers()
                        .firstValue("Location")
                        .get()
                        .removeSuffix("/preparation")
                postJson("$settlementPath/previews", """{"settlementMethod": "BY_CURRENCY"}""", accessToken, lockToken)
                // 달러를 받을 지훈이 확정 전에 여행을 나감
                jdbc.update("UPDATE trip_member SET status = 'LEFT', left_at = now() WHERE id = ?", friendId)

                // when
                val response = postJson("$settlementPath/confirm", """{"settlementMethod": "BY_CURRENCY"}""", accessToken, lockToken)

                // then
                val transferIds = findTransferIds(trip.tripId)
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                mapOf(
                                    "settlementId" to startedData["settlementId"],
                                    "tripId" to trip.tripId.toString(),
                                    "status" to "IN_PROGRESS",
                                    "settlementMethod" to "BY_CURRENCY",
                                    "expenseCount" to 2,
                                    "createdAt" to findSettlementCreatedAt(trip.tripId).toString(),
                                    "totals" to
                                        listOf(
                                            mapOf("currency" to "KRW", "amount" to "12000.00"),
                                            mapOf("currency" to "USD", "amount" to "20.50"),
                                        ),
                                    "hasDeletedRecords" to false,
                                    "tripMemberIds" to listOf(trip.adminId.toString(), friendId.toString(), guestId.toString()),
                                    "transfers" to
                                        listOf(
                                            mapOf(
                                                "transferId" to transferIds[0],
                                                "senderTripMemberId" to friendId.toString(),
                                                "receiverTripMemberId" to trip.adminId.toString(),
                                                "currency" to "KRW",
                                                "amount" to "6000.00",
                                                "receivedAt" to null,
                                                "isReceivable" to true,
                                            ),
                                            mapOf(
                                                "transferId" to transferIds[1],
                                                "senderTripMemberId" to guestId.toString(),
                                                "receiverTripMemberId" to trip.adminId.toString(),
                                                "currency" to "KRW",
                                                "amount" to "6000.00",
                                                "receivedAt" to null,
                                                "isReceivable" to true,
                                            ),
                                            mapOf(
                                                "transferId" to transferIds[2],
                                                "senderTripMemberId" to guestId.toString(),
                                                "receiverTripMemberId" to friendId.toString(),
                                                "currency" to "USD",
                                                "amount" to "10.25",
                                                "receivedAt" to null,
                                                "isReceivable" to false,
                                            ),
                                        ),
                                ),
                        )
                }
            }

            test("주고받을 금액이 없는 정산을 확정하면 200과 COMPLETED, 빈 배열인 transfers를 받는다") {
                // given
                val trip = createTrip()
                // 원화 12,000원: 관리자가 결제하고 혼자 부담
                val expenseId = insertExpenseWithShares(trip, "KRW", 12000, 12000, trip.adminId, listOf(Share(trip.adminId, 12000, 12000)))
                val accessToken = accessToken(trip.adminMemberId)
                val started = post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken)
                val startedData = body(started)["data"] as Map<*, *>
                val lockToken = startedData["lockToken"] as String
                val settlementPath =
                    started
                        .headers()
                        .firstValue("Location")
                        .get()
                        .removeSuffix("/preparation")
                postJson("$settlementPath/previews", """{"settlementMethod": "KRW_UNIFIED"}""", accessToken, lockToken)

                // when
                val response = postJson("$settlementPath/confirm", """{"settlementMethod": "KRW_UNIFIED"}""", accessToken, lockToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                mapOf(
                                    "settlementId" to startedData["settlementId"],
                                    "tripId" to trip.tripId.toString(),
                                    "status" to "COMPLETED",
                                    "settlementMethod" to "KRW_UNIFIED",
                                    "expenseCount" to 1,
                                    "createdAt" to findSettlementCreatedAt(trip.tripId).toString(),
                                    "totals" to listOf(mapOf("currency" to "KRW", "amount" to "12000.00")),
                                    "hasDeletedRecords" to false,
                                    "tripMemberIds" to listOf(trip.adminId.toString()),
                                    "transfers" to emptyList<Any>(),
                                ),
                        )
                }
            }

            test(
                "미리보기를 하지 않았거나 미리본 방식과 다르면 409 SETTLEMENT_PREVIEW_MISMATCH, 이미 발행한 정산을 다시 확정하면 409 SETTLEMENT_PREPARATION_INVALID를 반환하고 송금 관계를 다시 저장하지 않는다",
            ) {
                // given
                val trip = createTrip()
                val friendId = addTripMember(trip.tripId, createMember(), "지훈", "MEMBER", "MEMBER")
                val expenseId = insertExpenseWithShares(trip, "KRW", 12000, 12000, trip.adminId, listOf(Share(friendId, 12000, 12000)))
                val accessToken = accessToken(trip.adminMemberId)
                val started = post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken)
                val lockToken = (body(started)["data"] as Map<*, *>)["lockToken"] as String
                val settlementPath =
                    started
                        .headers()
                        .firstValue("Location")
                        .get()
                        .removeSuffix("/preparation")

                // when
                val notPreviewed = postJson("$settlementPath/confirm", """{"settlementMethod": "KRW_UNIFIED"}""", accessToken, lockToken)
                postJson("$settlementPath/previews", """{"settlementMethod": "KRW_UNIFIED"}""", accessToken, lockToken)
                val otherMethod = postJson("$settlementPath/confirm", """{"settlementMethod": "BY_CURRENCY"}""", accessToken, lockToken)
                val statusAfterMismatch =
                    jdbc.queryForObject("SELECT status::text FROM settlement WHERE trip_id = ?", String::class.java, trip.tripId)
                val confirmed = postJson("$settlementPath/confirm", """{"settlementMethod": "KRW_UNIFIED"}""", accessToken, lockToken)
                val transferIds = findTransferIds(trip.tripId)
                val confirmedAgain = postJson("$settlementPath/confirm", """{"settlementMethod": "KRW_UNIFIED"}""", accessToken, lockToken)

                // then
                val previewMismatch =
                    errorBody("SETTLEMENT_PREVIEW_MISMATCH", "정산 미리보기를 다시 확인해주세요.")
                assertSoftly {
                    notPreviewed.statusCode() shouldBe 409
                    body(notPreviewed) shouldBe previewMismatch
                    otherMethod.statusCode() shouldBe 409
                    body(otherMethod) shouldBe previewMismatch
                    statusAfterMismatch shouldBe "DRAFT"
                    confirmed.statusCode() shouldBe 200
                    transferIds.size shouldBe 1
                    confirmedAgain.statusCode() shouldBe 409
                    body(confirmedAgain) shouldBe
                        errorBody("SETTLEMENT_PREPARATION_INVALID", "정산 준비 시간이 지났거나 취소된 정산입니다. 정산을 다시 시작해주세요.")
                    findTransferIds(trip.tripId) shouldBe transferIds
                }
            }

            test("정산 방식이 없거나 null이거나 허용하지 않는 값이거나 정의하지 않은 필드를 보내면 400 COMMON_INVALID_REQUEST로 거절하고 정산을 발행하지 않는다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpenseWithShares(trip, "KRW", 12000, 12000, trip.adminId, listOf(Share(trip.adminId, 12000, 12000)))
                val accessToken = accessToken(trip.adminMemberId)
                val started = post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken)
                val lockToken = (body(started)["data"] as Map<*, *>)["lockToken"] as String
                val settlementPath =
                    started
                        .headers()
                        .firstValue("Location")
                        .get()
                        .removeSuffix("/preparation")
                postJson("$settlementPath/previews", """{"settlementMethod": "KRW_UNIFIED"}""", accessToken, lockToken)
                val requestBodies =
                    mapOf(
                        "본문 없음" to "",
                        "정산 방식 없음" to """{}""",
                        "정산 방식이 null" to """{"settlementMethod": null}""",
                        "DB에 저장하는 이름" to """{"settlementMethod": "SINGLE_CURRENCY"}""",
                        "소문자" to """{"settlementMethod": "krw_unified"}""",
                        "숫자" to """{"settlementMethod": 0}""",
                        "정의하지 않은 필드" to """{"settlementMethod": "KRW_UNIFIED", "expenseIds": ["$expenseId"]}""",
                    )

                // when
                val responses =
                    requestBodies.mapValues { (_, requestBody) -> postJson("$settlementPath/confirm", requestBody, accessToken, lockToken) }

                // then
                assertSoftly {
                    responses.mapValues { (_, response) -> response.statusCode() } shouldBe requestBodies.mapValues { 400 }
                    responses.mapValues { (_, response) -> body(response)["code"] } shouldBe
                        requestBodies.mapValues { "COMMON_INVALID_REQUEST" }
                    jdbc.queryForObject("SELECT status::text FROM settlement WHERE trip_id = ?", String::class.java, trip.tripId) shouldBe
                        "DRAFT"
                }
            }

            test("Access Token이 없으면 401, 잠금 토큰이 없거나 UUID 형식이 아니면 400, 다른 토큰이면 409 SETTLEMENT_PREPARATION_INVALID를 반환하고 정산을 발행하지 않는다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpenseWithShares(trip, "KRW", 12000, 12000, trip.adminId, listOf(Share(trip.adminId, 12000, 12000)))
                val accessToken = accessToken(trip.adminMemberId)
                val started = post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken)
                val lockToken = (body(started)["data"] as Map<*, *>)["lockToken"] as String
                val settlementPath =
                    started
                        .headers()
                        .firstValue("Location")
                        .get()
                        .removeSuffix("/preparation")
                val requestBody = """{"settlementMethod": "KRW_UNIFIED"}"""
                postJson("$settlementPath/previews", requestBody, accessToken, lockToken)
                val confirmPath = "$settlementPath/confirm"

                // when
                val withoutAccessToken = postJson(confirmPath, requestBody, token = null, lockToken = lockToken)
                val withoutLockToken = postJson(confirmPath, requestBody, accessToken, lockToken = null)
                val malformedLockToken = postJson(confirmPath, requestBody, accessToken, lockToken = "1234")
                val otherLockToken = postJson(confirmPath, requestBody, accessToken, lockToken = UUID.randomUUID().toString())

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
                    jdbc.queryForObject("SELECT status::text FROM settlement WHERE trip_id = ?", String::class.java, trip.tripId) shouldBe
                        "DRAFT"
                }
            }

            test(
                "관리자가 아니면 403 COMMON_FORBIDDEN, 정산이 없으면 404 COMMON_NOT_FOUND, 경로 ID가 숫자가 아니면 400 COMMON_INVALID_REQUEST를 반환하고 정산을 발행하지 않는다",
            ) {
                // given
                val trip = createTrip()
                val memberId = createMember()
                addTripMember(trip.tripId, memberId, "지훈", "MEMBER", "MEMBER")
                val expenseId = insertExpenseWithShares(trip, "KRW", 12000, 12000, trip.adminId, listOf(Share(trip.adminId, 12000, 12000)))
                val accessToken = accessToken(trip.adminMemberId)
                val started = post(trip.tripId, """{"expenseIds": ["$expenseId"]}""", accessToken)
                val lockToken = (body(started)["data"] as Map<*, *>)["lockToken"] as String
                val settlementPath =
                    started
                        .headers()
                        .firstValue("Location")
                        .get()
                        .removeSuffix("/preparation")
                val requestBody = """{"settlementMethod": "KRW_UNIFIED"}"""
                postJson("$settlementPath/previews", requestBody, accessToken, lockToken)
                val settlementId = (body(started)["data"] as Map<*, *>)["settlementId"]

                // when
                val forbidden = postJson("$settlementPath/confirm", requestBody, accessToken(memberId), lockToken)
                val notFound =
                    postJson("/api/v1/trips/${trip.tripId}/settlements/${Long.MAX_VALUE}/confirm", requestBody, accessToken, lockToken)
                val invalidPaths =
                    listOf(
                        "/api/v1/trips/trip-a/settlements/$settlementId/confirm",
                        "/api/v1/trips/${trip.tripId}/settlements/settlement-a/confirm",
                    ).map { postJson(it, requestBody, accessToken, lockToken) }

                // then
                assertSoftly {
                    forbidden.statusCode() shouldBe 403
                    body(forbidden) shouldBe errorBody("COMMON_FORBIDDEN", "요청을 수행할 권한이 없습니다.")
                    notFound.statusCode() shouldBe 404
                    body(notFound) shouldBe errorBody("COMMON_NOT_FOUND", "요청한 리소스를 찾을 수 없습니다.")
                    invalidPaths.map { it.statusCode() to body(it)["code"] } shouldBe List(2) { 400 to "COMMON_INVALID_REQUEST" }
                    jdbc.queryForObject("SELECT status::text FROM settlement WHERE trip_id = ?", String::class.java, trip.tripId) shouldBe
                        "DRAFT"
                }
            }
        }

        context("GET /api/v1/trips/{tripId}/settlements") {
            test("발행한 정산을 조회하면 200과 문자열 ID, 소수점 2자리 금액의 총액과 내 송금 총액, 페이지 정보를 받는다") {
                // given
                val trip = createTrip()
                val guestId = addTripMember(trip.tripId, null, "서연", "MEMBER", "GUEST")
                val settlementId = insertPublishedSettlement(trip, "IN_PROGRESS", "BY_CURRENCY", PUBLISHED_AT)
                // 서연이 10.00달러(14,000원)를 결제하고 관리자가 모두 부담
                includeInSettlement(
                    trip,
                    settlementId,
                    insertExpenseWithShares(trip, "USD", 1000, 14000, guestId, listOf(Share(trip.adminId, 1000, 14000))),
                )
                saveResult(
                    settlementId,
                    "USD",
                    total = 1000,
                    expenseCount = 1,
                    paid = mapOf(guestId to 1000L),
                    shared = mapOf(trip.adminId to 1000L),
                )
                insertTransfer(trip, settlementId, trip.adminId, guestId, "USD", 1000)
                insertPublishedSettlement(trip, "DRAFT", null, null)

                // when
                val response = getPath("/api/v1/trips/${trip.tripId}/settlements?page=0&size=20", accessToken(trip.adminMemberId))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                listOf(
                                    mapOf(
                                        "settlementId" to settlementId.toString(),
                                        "tripId" to trip.tripId.toString(),
                                        "status" to "IN_PROGRESS",
                                        "settlementMethod" to "BY_CURRENCY",
                                        "expenseCount" to 1,
                                        "createdAt" to PUBLISHED_AT.toString(),
                                        "totals" to listOf(mapOf("currency" to "USD", "amount" to "10.00")),
                                        "mySendTotals" to listOf(mapOf("currency" to "USD", "amount" to "10.00")),
                                    ),
                                ),
                            "page" to mapOf("page" to 0, "size" to 20, "totalElements" to 1, "hasNext" to false),
                        )
                }
            }

            test("상태 필터가 DRAFT이거나 허용하지 않는 값이거나 페이지 조건을 벗어나면 400 COMMON_INVALID_REQUEST, Access Token이 없으면 401을 반환한다") {
                // given
                val trip = createTrip()
                val path = "/api/v1/trips/${trip.tripId}/settlements"
                val queries =
                    mapOf(
                        "발행 전 준비 상태" to "?status=DRAFT",
                        "정의하지 않은 상태" to "?status=DONE",
                        "음수 페이지" to "?page=-1",
                        "0인 페이지 크기" to "?size=0",
                        "100을 넘는 페이지 크기" to "?size=101",
                    )

                // when
                val responses = queries.mapValues { getPath("$path${it.value}", accessToken(trip.adminMemberId)) }
                val withoutAccessToken = send("GET", path, null, null)

                // then
                assertSoftly {
                    responses.mapValues { (_, response) -> response.statusCode() to body(response)["code"] } shouldBe
                        queries.mapValues { 400 to "COMMON_INVALID_REQUEST" }
                    withoutAccessToken.statusCode() shouldBe 401
                }
            }
        }

        context("GET /api/v1/me/settlement-statements") {
            test("본인의 정산 목록과 상세를 200으로 받고, DRAFT 필터는 400, Access Token이 없으면 401이다") {
                // given
                val trip = createTrip()
                val guestId = addTripMember(trip.tripId, null, "서연", "MEMBER", "GUEST")
                val settlementId = insertPublishedSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
                includeInSettlement(
                    trip,
                    settlementId,
                    insertExpenseWithShares(trip, "KRW", 12000, 12000, trip.adminId, listOf(Share(guestId, 12000, 12000))),
                )
                saveResult(
                    settlementId,
                    "KRW",
                    total = 12000,
                    expenseCount = 1,
                    paid = mapOf(trip.adminId to 12000L),
                    shared = mapOf(guestId to 12000L),
                )
                val token = accessToken(trip.adminMemberId)
                val path = "/api/v1/me/settlement-statements"

                // when
                val list = getPath(path, token)
                val detail = getPath("$path/$settlementId", token)
                val draft = getPath("$path?status=DRAFT", token)
                val unauthorized = send("GET", path, null, null)

                // then
                assertSoftly {
                    list.statusCode() shouldBe 200
                    body(list)["data"] shouldBe
                        listOf(
                            mapOf(
                                "settlementId" to settlementId.toString(),
                                "tripId" to trip.tripId.toString(),
                                "tripName" to "도쿄 여행",
                                "tripStartDate" to "2026-11-05",
                                "tripEndDate" to "2026-11-07",
                                "status" to "IN_PROGRESS",
                                "settlementMethod" to "KRW_UNIFIED",
                                "expenseCount" to 1,
                                "createdAt" to PUBLISHED_AT.toString(),
                                "totals" to listOf(mapOf("currency" to "KRW", "amount" to "12000.00")),
                                "tripMemberId" to trip.adminId.toString(),
                                "mySendTotals" to emptyList<Any>(),
                            ),
                        )
                    detail.statusCode() shouldBe 200
                    (body(detail)["data"] as Map<*, *>)["tripMemberId"] shouldBe trip.adminId.toString()
                    draft.statusCode() shouldBe 400
                    unauthorized.statusCode() shouldBe 401
                }
            }
            test("tripId를 보내면 그 여행의 정산만 200으로 받고, 숫자가 아닌 값은 400이며, 참여하지 않은 여행은 빈 목록이다") {
                // given
                val trip = createTrip()
                val guestId = addTripMember(trip.tripId, null, "서연", "MEMBER", "GUEST")
                val tripSettlementId = insertPublishedSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
                includeInSettlement(
                    trip,
                    tripSettlementId,
                    insertExpenseWithShares(trip, "KRW", 12000, 12000, trip.adminId, listOf(Share(guestId, 12000, 12000))),
                )
                saveResult(
                    tripSettlementId,
                    "KRW",
                    total = 12000,
                    expenseCount = 1,
                    paid = mapOf(trip.adminId to 12000L),
                    shared = mapOf(guestId to 12000L),
                )
                val otherTrip = createTrip()
                val otherAdminId = addTripMember(otherTrip.tripId, trip.adminMemberId, "도윤", "MEMBER", "MEMBER")
                val otherGuestId = addTripMember(otherTrip.tripId, null, "서연", "MEMBER", "GUEST")
                val otherSettlementId = insertPublishedSettlement(otherTrip, "COMPLETED", "SINGLE_CURRENCY", PUBLISHED_AT.plusSeconds(60))
                includeInSettlement(
                    otherTrip,
                    otherSettlementId,
                    insertExpenseWithShares(otherTrip, "KRW", 8000, 8000, otherAdminId, listOf(Share(otherGuestId, 8000, 8000))),
                )
                saveResult(
                    otherSettlementId,
                    "KRW",
                    total = 8000,
                    expenseCount = 1,
                    paid = mapOf(otherAdminId to 8000L),
                    shared = mapOf(otherGuestId to 8000L),
                )
                val token = accessToken(trip.adminMemberId)
                val path = "/api/v1/me/settlement-statements"

                // when
                val all = getPath(path, token)
                val filtered = getPath("$path?tripId=${trip.tripId}", token)
                val withStatus = getPath("$path?tripId=${trip.tripId}&status=COMPLETED", token)
                val notMine = getPath("$path?tripId=${Long.MAX_VALUE}", token)
                val invalid = getPath("$path?tripId=abc", token)

                // then
                assertSoftly {
                    listOf(all, filtered, withStatus, notMine).map { it.statusCode() } shouldBe List(4) { 200 }
                    ids(all) shouldBe listOf(otherSettlementId.toString(), tripSettlementId.toString())
                    ids(filtered) shouldBe listOf(tripSettlementId.toString())
                    ((body(filtered)["page"] as Map<*, *>)["totalElements"]) shouldBe 1
                    ids(withStatus) shouldBe emptyList<String>()
                    ids(notMine) shouldBe emptyList<String>()
                    invalid.statusCode() shouldBe 400
                }
            }
            test("탈퇴 회원의 기록을 일부 삭제한 정산도 목록에 내 송금 총액을 반환하고 상세와 정산서의 hasDeletedRecords가 true다") {
                // given
                val trip = createTrip()
                val guestId = addTripMember(trip.tripId, null, "서연", "MEMBER", "GUEST")
                val settlementId = insertPublishedSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
                includeInSettlement(
                    trip,
                    settlementId,
                    insertExpenseWithShares(trip, "KRW", 12000, 12000, guestId, listOf(Share(trip.adminId, 12000, 12000))),
                )
                saveResult(
                    settlementId,
                    "KRW",
                    total = 12000,
                    expenseCount = 1,
                    paid = mapOf(guestId to 12000L),
                    shared = mapOf(trip.adminId to 12000L),
                )
                // 관리자가 보낼 송금 관계는 지워져 남아 있지 않습니다.
                jdbc.update("UPDATE settlement SET records_deleted_at = now() WHERE id = ?", settlementId)
                val token = accessToken(trip.adminMemberId)
                val tripPath = "/api/v1/trips/${trip.tripId}/settlements"
                val myPath = "/api/v1/me/settlement-statements"

                // when
                val tripList = getPath(tripPath, token)
                val myList = getPath(myPath, token)
                val detail = getPath("$tripPath/$settlementId", token)
                val statement = getPath("$tripPath/$settlementId/statements/$guestId", token)
                val myStatement = getPath("$myPath/$settlementId", token)

                // then
                assertSoftly {
                    listOf(tripList, myList, detail, statement, myStatement).map { it.statusCode() } shouldBe List(5) { 200 }
                    ((body(tripList)["data"] as List<*>).single() as Map<*, *>)["mySendTotals"] shouldBe
                        listOf(mapOf("currency" to "KRW", "amount" to "12000.00"))
                    ((body(myList)["data"] as List<*>).single() as Map<*, *>)["mySendTotals"] shouldBe
                        listOf(mapOf("currency" to "KRW", "amount" to "12000.00"))
                    (body(detail)["data"] as Map<*, *>)["hasDeletedRecords"] shouldBe true
                    (body(statement)["data"] as Map<*, *>)["hasDeletedRecords"] shouldBe true
                    (body(myStatement)["data"] as Map<*, *>)["hasDeletedRecords"] shouldBe true
                }
            }
        }

        context("POST /api/v1/trips/{tripId}/settlements/{settlementId}/cancel") {
            test("관리자가 취소하면 200과 CANCELED를 받고, 다시 취소하면 409 SETTLEMENT_CANCELLATION_NOT_ALLOWED를 받는다") {
                // given
                val trip = createTrip()
                val settlementId = insertPublishedSettlement(trip.tripId, "IN_PROGRESS")
                val path = "/api/v1/trips/${trip.tripId}/settlements/$settlementId/cancel"
                val accessToken = accessToken(trip.adminMemberId)

                // when
                val unauthorized = send("POST", path, token = null, lockToken = null)
                val canceled = send("POST", path, accessToken, lockToken = null)
                val again = send("POST", path, accessToken, lockToken = null)

                // then
                assertSoftly {
                    unauthorized.statusCode() shouldBe 401
                    canceled.statusCode() shouldBe 200
                    body(canceled) shouldBe mapOf("data" to mapOf("settlementId" to settlementId.toString(), "status" to "CANCELED"))
                    again.statusCode() shouldBe 409
                    body(again) shouldBe errorBody("SETTLEMENT_CANCELLATION_NOT_ALLOWED", "취소할 수 없는 정산입니다.")
                }
            }
        }

        context("POST /api/v1/trips/{tripId}/settlements/{settlementId}/transfers/{transferId}/receipt-confirmation") {
            test("수령인이 마지막 송금을 확인하면 200과 문자열 ID, 저장한 수령 확인 시각과 COMPLETED를 받는다") {
                // given
                val trip = createTrip()
                val senderId = addTripMember(trip.tripId, createMember(), "지훈", "MEMBER", "MEMBER")
                val settlementId = insertPublishedSettlement(trip.tripId, "IN_PROGRESS")
                val transferId = insertTransfer(trip.tripId, settlementId, senderId, trip.adminId)

                // when
                val response =
                    send("POST", receiptPath(trip.tripId, settlementId, transferId), accessToken(trip.adminMemberId), lockToken = null)

                // then
                val receivedAt =
                    checkNotNull(
                        jdbc.queryForObject("SELECT received_at FROM transfer WHERE id = ?", Timestamp::class.java, transferId),
                    ).toInstant()
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                mapOf(
                                    "transferId" to transferId.toString(),
                                    "receivedAt" to receivedAt.toString(),
                                    "settlementId" to settlementId.toString(),
                                    "status" to "COMPLETED",
                                ),
                        )
                }
            }

            test(
                "Access Token이 없으면 401, 수령인이 아니면 403, 송금이 없으면 404, 이미 확인한 송금이면 409 SETTLEMENT_RECEIPT_NOT_ALLOWED, " +
                    "경로 ID가 숫자가 아니면 400 COMMON_INVALID_REQUEST를 반환한다",
            ) {
                // given
                val trip = createTrip()
                val senderMemberId = createMember()
                val senderId = addTripMember(trip.tripId, senderMemberId, "지훈", "MEMBER", "MEMBER")
                val settlementId = insertPublishedSettlement(trip.tripId, "IN_PROGRESS")
                val transferId = insertTransfer(trip.tripId, settlementId, senderId, trip.adminId)
                val receivedTransferId = insertTransfer(trip.tripId, settlementId, senderId, trip.adminId, receivedAt = Instant.now())
                val accessToken = accessToken(trip.adminMemberId)

                // when
                val unauthorized = send("POST", receiptPath(trip.tripId, settlementId, transferId), token = null, lockToken = null)
                val forbidden =
                    send("POST", receiptPath(trip.tripId, settlementId, transferId), accessToken(senderMemberId), lockToken = null)
                val notFound = send("POST", receiptPath(trip.tripId, settlementId, Long.MAX_VALUE), accessToken, lockToken = null)
                val alreadyReceived =
                    send("POST", receiptPath(trip.tripId, settlementId, receivedTransferId), accessToken, lockToken = null)
                val invalidPaths =
                    listOf(
                        "/api/v1/trips/trip-a/settlements/$settlementId/transfers/$transferId/receipt-confirmation",
                        "/api/v1/trips/${trip.tripId}/settlements/settlement-a/transfers/$transferId/receipt-confirmation",
                        "/api/v1/trips/${trip.tripId}/settlements/$settlementId/transfers/transfer-a/receipt-confirmation",
                    ).map { send("POST", it, accessToken, lockToken = null) }

                // then
                assertSoftly {
                    unauthorized.statusCode() shouldBe 401
                    forbidden.statusCode() shouldBe 403
                    body(forbidden) shouldBe errorBody("COMMON_FORBIDDEN", "요청을 수행할 권한이 없습니다.")
                    notFound.statusCode() shouldBe 404
                    body(notFound) shouldBe errorBody("COMMON_NOT_FOUND", "요청한 리소스를 찾을 수 없습니다.")
                    alreadyReceived.statusCode() shouldBe 409
                    body(alreadyReceived) shouldBe errorBody("SETTLEMENT_RECEIPT_NOT_ALLOWED", "수령을 확인할 수 없는 송금입니다.")
                    invalidPaths.map { it.statusCode() to body(it)["code"] } shouldBe List(3) { 400 to "COMMON_INVALID_REQUEST" }
                    jdbc.queryForObject("SELECT received_at FROM transfer WHERE id = ?", Timestamp::class.java, transferId) shouldBe null
                }
            }
        }

        context("GET /api/v1/trips/{tripId}/settlements/{settlementId}") {
            test("발행한 정산을 조회하면 200과 확정 응답과 같은 형식의 총액, 정산서 조회 대상과 송금 관계를 받는다") {
                // given
                val trip = createTrip()
                val guestId = addTripMember(trip.tripId, null, "서연", "MEMBER", "GUEST")
                val settlementId = insertPublishedSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
                includeInSettlement(
                    trip,
                    settlementId,
                    insertExpenseWithShares(trip, "KRW", 12000, 12000, trip.adminId, listOf(Share(guestId, 12000, 12000))),
                )
                saveResult(
                    settlementId,
                    "KRW",
                    total = 12000,
                    expenseCount = 1,
                    paid = mapOf(trip.adminId to 12000L),
                    shared = mapOf(guestId to 12000L),
                )
                val transferId = insertTransfer(trip, settlementId, guestId, trip.adminId, "KRW", 12000)

                // when
                val response = getPath("/api/v1/trips/${trip.tripId}/settlements/$settlementId", accessToken(trip.adminMemberId))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                mapOf(
                                    "settlementId" to settlementId.toString(),
                                    "tripId" to trip.tripId.toString(),
                                    "status" to "IN_PROGRESS",
                                    "settlementMethod" to "KRW_UNIFIED",
                                    "expenseCount" to 1,
                                    "createdAt" to PUBLISHED_AT.toString(),
                                    "totals" to listOf(mapOf("currency" to "KRW", "amount" to "12000.00")),
                                    "hasDeletedRecords" to false,
                                    "tripMemberIds" to listOf(trip.adminId.toString(), guestId.toString()),
                                    "transfers" to
                                        listOf(
                                            mapOf(
                                                "transferId" to transferId.toString(),
                                                "senderTripMemberId" to guestId.toString(),
                                                "receiverTripMemberId" to trip.adminId.toString(),
                                                "currency" to "KRW",
                                                "amount" to "12000.00",
                                                "receivedAt" to null,
                                                "isReceivable" to true,
                                            ),
                                        ),
                                ),
                        )
                }
            }

            test("발행 전 준비인 정산을 조회하면 404 COMMON_NOT_FOUND를 반환한다") {
                // given
                val trip = createTrip()
                val draftId = insertPublishedSettlement(trip, "DRAFT", null, null)

                // when
                val response = getPath("/api/v1/trips/${trip.tripId}/settlements/$draftId", accessToken(trip.adminMemberId))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 404
                    body(response) shouldBe errorBody("COMMON_NOT_FOUND", "요청한 리소스를 찾을 수 없습니다.")
                }
            }
        }

        context("GET /api/v1/trips/{tripId}/settlements/{settlementId}/statements/{tripMemberId}") {
            test("참여자의 정산서를 조회하면 200과 여행 이름, 참여자 이름, 잔액, 송금 관계와 소수점 2자리 금액의 결제 상세를 받는다") {
                // given
                val trip = createTrip()
                val guestId = addTripMember(trip.tripId, null, "서연", "MEMBER", "GUEST")
                val settlementId = insertPublishedSettlement(trip, "IN_PROGRESS", "BY_CURRENCY", PUBLISHED_AT)
                val expenseId = insertExpenseWithShares(trip, "USD", 1000, 14000, trip.adminId, listOf(Share(guestId, 1000, 14000)))
                includeInSettlement(trip, settlementId, expenseId)
                saveResult(
                    settlementId,
                    "USD",
                    total = 1000,
                    expenseCount = 1,
                    paid = mapOf(trip.adminId to 1000L),
                    shared = mapOf(guestId to 1000L),
                )
                val transferId = insertTransfer(trip, settlementId, guestId, trip.adminId, "USD", 1000)

                // when
                val response =
                    getPath("/api/v1/trips/${trip.tripId}/settlements/$settlementId/statements/$guestId", accessToken(trip.adminMemberId))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                mapOf(
                                    "settlementId" to settlementId.toString(),
                                    "tripId" to trip.tripId.toString(),
                                    "tripName" to "도쿄 여행",
                                    "status" to "IN_PROGRESS",
                                    "settlementMethod" to "BY_CURRENCY",
                                    "expenseCount" to 1,
                                    "createdAt" to PUBLISHED_AT.toString(),
                                    "totals" to listOf(mapOf("currency" to "USD", "amount" to "10.00", "expenseCount" to 1)),
                                    "hasDeletedRecords" to false,
                                    "tripMemberId" to guestId.toString(),
                                    "participants" to
                                        listOf(
                                            mapOf(
                                                "tripMemberId" to trip.adminId.toString(),
                                                "tripNickname" to "민지",
                                                "participantStatus" to "MEMBER",
                                            ),
                                            mapOf(
                                                "tripMemberId" to guestId.toString(),
                                                "tripNickname" to "서연",
                                                "participantStatus" to "GUEST",
                                            ),
                                        ),
                                    "balances" to listOf(balance(guestId.toString(), "USD", "0.00", "10.00", "-10.00")),
                                    "transfers" to
                                        listOf(
                                            mapOf(
                                                "transferId" to transferId.toString(),
                                                "senderTripMemberId" to guestId.toString(),
                                                "receiverTripMemberId" to trip.adminId.toString(),
                                                "currency" to "USD",
                                                "amount" to "10.00",
                                                "receivedAt" to null,
                                                "isReceivable" to true,
                                            ),
                                        ),
                                    "expenses" to
                                        listOf(
                                            mapOf(
                                                "expenseId" to expenseId.toString(),
                                                "name" to "식사",
                                                "paidDate" to "2026-11-05",
                                                "paymentMethod" to "CARD",
                                                "currency" to "USD",
                                                "exchangeRate" to "1.00",
                                                "amount" to "10.00",
                                                "shareAmount" to "10.00",
                                                "amountKrw" to "14000.00",
                                                "shareAmountKrw" to "14000.00",
                                                "payerTripMemberId" to trip.adminId.toString(),
                                            ),
                                        ),
                                ),
                        )
                }
            }

            test("결제자나 부담자가 아닌 참여자의 정산서를 요청하면 404 COMMON_NOT_FOUND를 반환한다") {
                // given
                val trip = createTrip()
                val guestId = addTripMember(trip.tripId, null, "서연", "MEMBER", "GUEST")
                val settlementId = insertPublishedSettlement(trip, "IN_PROGRESS", "SINGLE_CURRENCY", PUBLISHED_AT)
                includeInSettlement(
                    trip,
                    settlementId,
                    insertExpenseWithShares(trip, "KRW", 12000, 12000, trip.adminId, listOf(Share(trip.adminId, 12000, 12000))),
                )
                saveResult(
                    settlementId,
                    "KRW",
                    total = 12000,
                    expenseCount = 1,
                    paid = mapOf(trip.adminId to 12000L),
                    shared = mapOf(trip.adminId to 12000L),
                )

                // when
                val response =
                    getPath("/api/v1/trips/${trip.tripId}/settlements/$settlementId/statements/$guestId", accessToken(trip.adminMemberId))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 404
                    body(response) shouldBe errorBody("COMMON_NOT_FOUND", "요청한 리소스를 찾을 수 없습니다.")
                }
            }
        }
    }

    private fun receiptPath(
        tripId: Long,
        settlementId: Long,
        transferId: Long,
    ): String = "/api/v1/trips/$tripId/settlements/$settlementId/transfers/$transferId/receipt-confirmation"

    /** 발행한 정산을 [status]로 넣습니다. */
    private fun insertPublishedSettlement(
        tripId: Long,
        status: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, status, settlement_method, created_at, updated_at) " +
                    "VALUES (?, ?::settlement_status, 'BY_CURRENCY', now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                status,
            ),
        )

    /** 원화 10,000원 송금 관계를 넣습니다. [receivedAt]을 주면 그 시각에 수령을 확인한 송금입니다. */
    private fun insertTransfer(
        tripId: Long,
        settlementId: Long,
        senderTripMemberId: Long,
        receiverTripMemberId: Long,
        receivedAt: Instant? = null,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO transfer (settlement_id, trip_id, sender_trip_member_id, receiver_trip_member_id, currency, amount, " +
                    "received_at, created_at, updated_at) VALUES (?, ?, ?, ?, 'KRW', 10000, ?, now(), now()) RETURNING id",
                Long::class.java,
                settlementId,
                tripId,
                senderTripMemberId,
                receiverTripMemberId,
                receivedAt?.let { Timestamp.from(it) },
            ),
        )

    /** 발행 시각이 [createdAt]인 정산을 넣습니다. 상태가 `DRAFT`이면 발행 시각과 정산 방식을 비웁니다. */
    private fun insertPublishedSettlement(
        trip: TripFixture,
        status: String,
        settlementMethod: String?,
        createdAt: Instant?,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, status, settlement_method, settlement_currency, preparation_lock_owner_trip_member_id, " +
                    "created_at, updated_at) VALUES (?, ?::settlement_status, ?::settlement_method, ?, ?, ?, now()) RETURNING id",
                Long::class.java,
                trip.tripId,
                status,
                settlementMethod,
                if (settlementMethod == "SINGLE_CURRENCY") "KRW" else null,
                trip.adminId,
                createdAt?.let { Timestamp.from(it) },
            ),
        )

    /** 확정할 때처럼 정산 통화 하나의 총액과 참여자 ID별 결제액 [paid]와 부담액 [shared]를 저장합니다. 금액은 통화의 최소 단위 정수입니다. */
    private fun saveResult(
        settlementId: Long,
        currency: String,
        total: Long,
        expenseCount: Int,
        paid: Map<Long, Long>,
        shared: Map<Long, Long>,
    ) {
        settlementRepository.saveSettlementResult(
            totals = listOf(SettlementTotal(settlementId, currency, total, expenseCount)),
            balances =
                (paid.keys + shared.keys).map {
                    SettlementBalance(settlementId, it, currency, paidAmount = paid[it] ?: 0, shareAmount = shared[it] ?: 0)
                },
        )
    }

    /** 확정할 때처럼 지출과 부담액을 스냅샷으로 복사해 정산에 포함합니다. */
    private fun includeInSettlement(
        trip: TripFixture,
        settlementId: Long,
        expenseId: Long,
    ) {
        jdbc.update(
            "INSERT INTO settlement_expense (settlement_id, trip_id, expense_id, name, paid_date, payment_method, " +
                "payer_trip_member_id, currency, amount, exchange_rate, krw_amount, created_at, updated_at) " +
                "SELECT ?, trip_id, id, name, paid_date, payment_method, payer_trip_member_id, currency, amount, exchange_rate, " +
                "krw_amount, now(), now() FROM expense WHERE id = ? AND trip_id = ?",
            settlementId,
            expenseId,
            trip.tripId,
        )
        jdbc.update(
            "INSERT INTO settlement_expense_share (settlement_expense_id, trip_member_id, amount, krw_amount) " +
                "SELECT se.id, sa.trip_member_id, sa.amount, sa.krw_amount FROM settlement_expense se " +
                "JOIN expense_share_amount sa ON sa.expense_id = se.expense_id WHERE se.settlement_id = ? AND se.expense_id = ?",
            settlementId,
            expenseId,
        )
    }

    /** 수령 확인 전인 송금 관계를 넣습니다. 금액은 통화의 최소 단위 정수입니다. */
    private fun insertTransfer(
        trip: TripFixture,
        settlementId: Long,
        sender: Long,
        receiver: Long,
        currency: String,
        amount: Long,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO transfer (settlement_id, trip_id, sender_trip_member_id, receiver_trip_member_id, currency, amount, " +
                    "created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, now(), now()) RETURNING id",
                Long::class.java,
                settlementId,
                trip.tripId,
                sender,
                receiver,
                currency,
                amount,
            ),
        )

    private fun getPath(
        path: String,
        token: String,
    ): HttpResponse<String> = send("GET", path, token, null)

    /** [tripId]의 송금 관계 ID를 저장한 순서대로 문자열로 읽습니다. */
    private fun findTransferIds(tripId: Long): List<String> =
        jdbc
            .queryForList(
                "SELECT id FROM transfer WHERE trip_id = ? ORDER BY id",
                Long::class.java,
                tripId,
            ).filterNotNull()
            .map { it.toString() }

    /** [tripId]에 하나뿐인 정산의 저장된 발행 시각입니다. */
    private fun findSettlementCreatedAt(tripId: Long): Instant =
        checkNotNull(
            jdbc.queryForObject("SELECT created_at FROM settlement WHERE trip_id = ?", Timestamp::class.java, tripId),
        ).toInstant()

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

    /** 정산에 포함되지 않은 지출과 부담액을 넣습니다. 금액은 통화의 최소 단위 정수입니다. */
    private fun insertExpenseWithShares(
        trip: TripFixture,
        currency: String,
        amount: Long,
        krwAmount: Long,
        payerTripMemberId: Long,
        shares: List<Share>,
    ): Long {
        val expenseId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, " +
                        "currency, paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, " +
                        "exchange_rate_source, krw_amount, created_at, updated_at) " +
                        "VALUES (?, ?, '식사', 'EQUAL', ?, 0, ?, ?, '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', ?, now(), now()) RETURNING id",
                    Long::class.java,
                    trip.tripId,
                    UUID.randomUUID(),
                    amount,
                    amount,
                    currency,
                    payerTripMemberId,
                    payerTripMemberId,
                    krwAmount,
                ),
            )
        shares.forEach {
            jdbc.update(
                "INSERT INTO expense_share_amount (expense_id, trip_id, trip_member_id, amount, krw_amount, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?, ?, now(), now())",
                expenseId,
                trip.tripId,
                it.tripMemberId,
                it.amount,
                it.krwAmount,
            )
        }
        return expenseId
    }

    /** [insertExpenseWithShares]로 넣은 지출의 미리보기 지출 내역입니다. 이름과 결제 날짜는 그 함수가 넣는 값입니다. */
    private fun previewExpense(
        expenseId: Long,
        currency: String,
        shareAmount: String,
        shareAmountKrw: String,
        payerTripMemberId: Long,
    ): Map<String, String> =
        mapOf(
            "expenseId" to expenseId.toString(),
            "name" to "식사",
            "paidDate" to "2026-11-05",
            "currency" to currency,
            "shareAmount" to shareAmount,
            "shareAmountKrw" to shareAmountKrw,
            "payerTripMemberId" to payerTripMemberId.toString(),
        )

    /** 통화별 정산 응답의 잔액 한 건입니다. 결제 통화별 부담액 필드가 없습니다. */
    private fun balance(
        tripMemberId: String,
        currency: String,
        paidAmount: String,
        shareAmount: String,
        balance: String,
    ): Map<String, String> =
        mapOf(
            "tripMemberId" to tripMemberId,
            "currency" to currency,
            "paidAmount" to paidAmount,
            "shareAmount" to shareAmount,
            "balance" to balance,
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

    /** [requestBody]를 JSON 본문으로 [path]에 POST합니다. */
    private fun postJson(
        path: String,
        requestBody: String,
        token: String?,
        lockToken: String?,
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder(URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}$path"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
        if (token != null) {
            request.header("Authorization", "Bearer $token")
        }
        if (lockToken != null) {
            request.header("X-Lock-Token", lockToken)
        }
        return httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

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

    /** 목록 응답의 `data`에서 정산 ID를 순서대로 읽습니다. */
    private fun ids(response: HttpResponse<String>): List<Any?> =
        (body(response)["data"] as List<*>).map { (it as Map<*, *>)["settlementId"] }

    private fun errorBody(
        code: String,
        message: String,
    ): Map<String, Any?> = mapOf("code" to code, "message" to message, "errors" to null)

    /** 부담액 한 줄입니다. 금액은 통화의 최소 단위 정수입니다. */
    private data class Share(
        val tripMemberId: Long,
        val amount: Long,
        val krwAmount: Long,
    )

    private data class TripFixture(
        val tripId: Long,
        val adminMemberId: Long,
        val adminId: Long,
    )

    companion object {
        private val PUBLISHED_AT: Instant = Instant.parse("2026-11-08T01:00:00Z")
    }
}
