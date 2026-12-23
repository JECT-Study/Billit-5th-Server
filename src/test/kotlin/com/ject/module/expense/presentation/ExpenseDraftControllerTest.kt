package com.ject.module.expense.presentation

import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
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
class ExpenseDraftControllerTest : IntegrationTestSupport() {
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

        context("POST /api/v1/trips/{tripId}/expense-drafts") {
            test("지출명만 보내면 201, 지출 임시저장본 Location과 입력하지 않은 값을 null과 빈 배열로 담은 지출 임시저장본을 받는다") {
                // given
                val trip = createTrip()

                // when
                val response =
                    send(
                        "POST",
                        draftsPath(trip.tripId),
                        """{"name": "식사"}""",
                        accessToken(trip.memberMemberId),
                        UUID.randomUUID().toString(),
                    )

                // then
                val expenseDraftId = findDraftIds(trip.tripId).single()
                val data = body(response)["data"] as Map<*, *>
                assertSoftly {
                    response.statusCode() shouldBe 201
                    response.headers().firstValue("Location").orElse(null) shouldBe "${draftsPath(trip.tripId)}/$expenseDraftId"
                    data - "savedAt" shouldBe
                        mapOf(
                            "expenseDraftId" to expenseDraftId.toString(),
                            "tripId" to trip.tripId.toString(),
                            "name" to "식사",
                            "splitType" to "EQUAL",
                            "currency" to null,
                            "paidDate" to null,
                            "paymentMethod" to null,
                            "payerTripMemberId" to null,
                            "amount" to null,
                            "discountAmount" to null,
                            "exchangeRate" to null,
                            "exchangeRateSource" to null,
                            "exchangeRateProvider" to null,
                            "exchangeRateBaseDate" to null,
                            "tripMemberIds" to emptyList<Any>(),
                            "items" to emptyList<Any>(),
                        )
                    data["savedAt"] shouldNotBe null
                }
            }

            test("선택 필드를 모두 null로 보내도 201로 저장하고 분배 방식은 EQUAL로 저장한다") {
                // given
                val trip = createTrip()
                val requestBody =
                    jsonMapper.writeValueAsString(
                        mapOf("name" to "식사") + OPTIONAL_FIELDS.associateWith { null },
                    )

                // when
                val response =
                    send("POST", draftsPath(trip.tripId), requestBody, accessToken(trip.memberMemberId), UUID.randomUUID().toString())

                // then
                val data = body(response)["data"] as Map<*, *>
                assertSoftly {
                    response.statusCode() shouldBe 201
                    data["splitType"] shouldBe "EQUAL"
                    data["tripMemberIds"] shouldBe emptyList<Any>()
                    data["items"] shouldBe emptyList<Any>()
                }
            }

            test("환율 0.00과 여행에 없거나 겹친 참여자 ID도 필드 사이 조건을 검증하지 않고 받은 그대로 저장한다") {
                // given
                val trip = createTrip()
                val requestBody =
                    jsonMapper.writeValueAsString(
                        mapOf(
                            "name" to "식사",
                            "currency" to "USD",
                            "exchangeRate" to "0.00",
                            "payerTripMemberId" to "99999",
                            "tripMemberIds" to listOf("99999", "99999", trip.memberId.toString()),
                        ),
                    )

                // when
                val response =
                    send("POST", draftsPath(trip.tripId), requestBody, accessToken(trip.memberMemberId), UUID.randomUUID().toString())

                // then
                val data = body(response)["data"] as Map<*, *>
                assertSoftly {
                    response.statusCode() shouldBe 201
                    data["exchangeRate"] shouldBe "0.00"
                    data["payerTripMemberId"] shouldBe "99999"
                    data["tripMemberIds"] shouldBe listOf("99999", "99999", trip.memberId.toString())
                }
            }

            test("같은 고유키로 다시 보내면 201과 같은 Location으로 처음 만든 지출 임시저장본을 받는다") {
                // given
                val trip = createTrip()
                val accessToken = accessToken(trip.memberMemberId)
                val idempotencyKey = UUID.randomUUID().toString()
                val first = send("POST", draftsPath(trip.tripId), """{"name": "식사"}""", accessToken, idempotencyKey)

                // when
                val replayed = send("POST", draftsPath(trip.tripId), """{"name": "다른 이름"}""", accessToken, idempotencyKey)

                // then
                assertSoftly {
                    replayed.statusCode() shouldBe 201
                    replayed.headers().firstValue("Location") shouldBe first.headers().firstValue("Location")
                    body(replayed) shouldBe body(first)
                    findDraftIds(trip.tripId).size shouldBe 1
                }
            }

            test("형식이나 범위를 벗어난 요청은 400 COMMON_INVALID_REQUEST를 반환하고 지출 임시저장본을 저장하지 않는다") {
                // given
                val trip = createTrip()
                val accessToken = accessToken(trip.memberMemberId)
                val valid = mapOf("name" to "식사")
                val ids = List(11) { (it + 1).toString() }
                val requests =
                    mapOf(
                        "지출명 누락" to emptyMap(),
                        "지출명 null" to mapOf("name" to null),
                        "공백만 입력한 지출명" to mapOf("name" to "  "),
                        "21자 지출명" to mapOf("name" to "가".repeat(21)),
                        "DB 값인 분배 방식" to valid + ("splitType" to "ITEM"),
                        "허용하지 않는 통화" to valid + ("currency" to "VND"),
                        "날짜 형식이 아닌 결제 날짜" to valid + ("paidDate" to "2026/11/05"),
                        "허용하지 않는 결제 수단" to valid + ("paymentMethod" to "POINT"),
                        "숫자가 아닌 결제자 ID" to valid + ("payerTripMemberId" to "participant-a"),
                        "0인 결제자 ID" to valid + ("payerTripMemberId" to "0"),
                        "BIGINT 범위를 넘는 결제자 ID" to valid + ("payerTripMemberId" to "9223372036854775808"),
                        "빈 문자열 금액" to valid + ("amount" to ""),
                        "소수점이 없는 금액" to valid + ("amount" to "12000"),
                        "음수 금액" to valid + ("amount" to "-1.00"),
                        "정수부 11자리 금액" to valid + ("amount" to "10000000000.00"),
                        "소수점 이하 3자리 할인액" to valid + ("discountAmount" to "1.000"),
                        "소수점 이하 3자리 환율" to valid + ("exchangeRate" to "1400.125"),
                        "허용하지 않는 환율 결정 방식" to valid + ("exchangeRateSource" to "BANK"),
                        "공백만 입력한 제공 기관" to valid + ("exchangeRateProvider" to "  "),
                        "51자 제공 기관" to valid + ("exchangeRateProvider" to "E".repeat(51)),
                        "날짜 형식이 아닌 기준일" to valid + ("exchangeRateBaseDate" to "2026/11/05"),
                        "부담자 11명" to valid + ("tripMemberIds" to ids),
                        "부담자 목록 안의 null" to valid + ("tripMemberIds" to listOf("1", null)),
                        "음수인 부담자 ID" to valid + ("tripMemberIds" to listOf("-1")),
                        "품목 목록 안의 null" to valid + ("items" to listOf(null)),
                        "빈 품목명" to valid + ("items" to listOf(mapOf("name" to ""))),
                        "공백만 입력한 품목 원문 이름" to valid + ("items" to listOf(mapOf("originalName" to "  "))),
                        "101자 품목 원문 이름" to valid + ("items" to listOf(mapOf("originalName" to "a".repeat(101)))),
                        "형식이 다른 품목 금액" to valid + ("items" to listOf(mapOf("amount" to "30"))),
                        "품목 부담자 11명" to valid + ("items" to listOf(mapOf("tripMemberIds" to ids))),
                        "숫자가 아닌 품목 부담자 ID" to valid + ("items" to listOf(mapOf("tripMemberIds" to listOf("participant-a")))),
                        "명세에 없는 필드" to valid + ("memo" to "메모"),
                        "명세에 없는 품목 필드" to valid + ("items" to listOf(mapOf("sortOrder" to 1))),
                        "빈 문자열 분배 방식" to valid + ("splitType" to ""),
                        "빈 문자열 통화" to valid + ("currency" to ""),
                        "빈 문자열 결제 날짜" to valid + ("paidDate" to ""),
                        "빈 문자열 결제 수단" to valid + ("paymentMethod" to ""),
                        "빈 문자열 결제자 ID" to valid + ("payerTripMemberId" to ""),
                        "빈 문자열 할인액" to valid + ("discountAmount" to ""),
                        "빈 문자열 환율" to valid + ("exchangeRate" to ""),
                        "빈 문자열 환율 결정 방식" to valid + ("exchangeRateSource" to ""),
                        "빈 문자열 제공 기관" to valid + ("exchangeRateProvider" to ""),
                        "빈 문자열 기준일" to valid + ("exchangeRateBaseDate" to ""),
                        "공백만 입력한 결제 날짜" to valid + ("paidDate" to " "),
                        "숫자인 결제 날짜" to valid + ("paidDate" to 20397),
                        "빈 문자열 부담자 ID" to valid + ("tripMemberIds" to listOf("")),
                        "빈 문자열 품목 금액" to valid + ("items" to listOf(mapOf("amount" to ""))),
                    )

                // when
                val responses =
                    requests.mapValues {
                        send(
                            "POST",
                            draftsPath(trip.tripId),
                            jsonMapper.writeValueAsString(it.value),
                            accessToken,
                            UUID.randomUUID().toString(),
                        )
                    }

                // then
                assertSoftly {
                    responses.mapValues { it.value.statusCode() } shouldBe requests.mapValues { 400 }
                    responses.mapValues { body(it.value)["code"] } shouldBe requests.mapValues { "COMMON_INVALID_REQUEST" }
                    findDraftIds(trip.tripId) shouldBe emptyList()
                }
            }

            test("Idempotency-Key가 없거나 UUID 형식이 아니거나 여행 ID가 숫자가 아니면 400을 반환한다") {
                // given
                val trip = createTrip()
                val accessToken = accessToken(trip.memberMemberId)

                // when
                val responses =
                    mapOf(
                        "고유키 누락" to send("POST", draftsPath(trip.tripId), """{"name": "식사"}""", accessToken, null),
                        "UUID가 아닌 고유키" to send("POST", draftsPath(trip.tripId), """{"name": "식사"}""", accessToken, "draft-key"),
                        "숫자가 아닌 여행 ID" to
                            send(
                                "POST",
                                "/api/v1/trips/wrong/expense-drafts",
                                """{"name": "식사"}""",
                                accessToken,
                                UUID.randomUUID().toString(),
                            ),
                    )

                // then
                assertSoftly {
                    responses.mapValues { it.value.statusCode() } shouldBe responses.mapValues { 400 }
                    body(responses.getValue("고유키 누락")) shouldBe errorBody("COMMON_INVALID_REQUEST", "요청이 올바르지 않습니다.")
                    findDraftIds(trip.tripId) shouldBe emptyList()
                }
            }

            test("확정 전 여행이나 다른 회원이 쓴 고유키면 지출 오류 코드와 안내 문구를 반환한다") {
                // given
                val trip = createTrip()
                val unconfirmedTrip = createTrip(status = "UNCONFIRMED")
                val usedKey = UUID.randomUUID().toString()
                send("POST", draftsPath(trip.tripId), """{"name": "식사"}""", accessToken(trip.memberMemberId), usedKey)

                // when
                val notConfirmed =
                    send(
                        "POST",
                        draftsPath(unconfirmedTrip.tripId),
                        """{"name": "식사"}""",
                        accessToken(unconfirmedTrip.memberMemberId),
                        UUID.randomUUID().toString(),
                    )
                val reused = send("POST", draftsPath(trip.tripId), """{"name": "식사"}""", accessToken(trip.adminMemberId), usedKey)

                // then
                assertSoftly {
                    notConfirmed.statusCode() shouldBe 409
                    body(notConfirmed) shouldBe errorBody("EXPENSE_TRIP_NOT_CONFIRMED", "여행을 확정한 뒤에 지출을 등록할 수 있습니다.")
                    reused.statusCode() shouldBe 409
                    body(reused) shouldBe errorBody("EXPENSE_IDEMPOTENCY_KEY_REUSED", "이미 사용된 지출 등록 요청입니다. 다시 시도해주세요.")
                }
            }

            test("Access Token 없이 요청하면 401을 반환한다") {
                // given
                val trip = createTrip()

                // when
                val response = send("POST", draftsPath(trip.tripId), """{"name": "식사"}""", null, UUID.randomUUID().toString())

                // then
                response.statusCode() shouldBe 401
            }
        }

        context("GET /api/v1/trips/{tripId}/expense-drafts") {
            test("본인이 저장한 지출 임시저장본을 ExpenseDraftSummary 목록과 page로 받는다") {
                // given
                val trip = createTrip()
                val expenseDraftId =
                    createDraft(trip.tripId, trip.memberMemberId, """{"name": "식사", "currency": "USD", "amount": "88.00"}""")
                createDraft(trip.tripId, trip.adminMemberId, """{"name": "관리자 지출"}""")
                jdbc.update("UPDATE expense_draft SET updated_at = '2026-11-05T03:00:00Z' WHERE id = ?", expenseDraftId)

                // when
                val response = get("${draftsPath(trip.tripId)}?page=0&size=20", accessToken(trip.memberMemberId))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                listOf(
                                    mapOf(
                                        "expenseDraftId" to expenseDraftId.toString(),
                                        "tripId" to trip.tripId.toString(),
                                        "tripName" to "도쿄 여행",
                                        "name" to "식사",
                                        "amount" to "88.00",
                                        "currency" to "USD",
                                        "savedAt" to "2026-11-05T03:00:00Z",
                                    ),
                                ),
                            "page" to mapOf("page" to 0, "size" to 20, "totalElements" to 1, "hasNext" to false),
                        )
                }
            }

            test("page나 size가 정수가 아니거나 범위를 벗어나거나 여행 ID가 숫자가 아니면 400을 반환한다") {
                // given
                val trip = createTrip()
                val accessToken = accessToken(trip.memberMemberId)

                // when
                val responses =
                    listOf("page=-1", "size=0", "size=101", "page=first").associateWith {
                        get("${draftsPath(trip.tripId)}?$it", accessToken)
                    }
                val wrongTripId = get("/api/v1/trips/wrong/expense-drafts", accessToken)

                // then
                assertSoftly {
                    responses.mapValues { it.value.statusCode() } shouldBe responses.mapValues { 400 }
                    wrongTripId.statusCode() shouldBe 400
                    body(wrongTripId) shouldBe invalidValueBody("tripId")
                }
            }
        }

        context("GET /api/v1/trips/{tripId}/expense-drafts/{expenseDraftId}") {
            test("품목 원문 이름 없이 저장된 이전 지출 임시저장본은 품목의 originalName을 null로 받는다") {
                // given
                val trip = createTrip()
                val accessToken = accessToken(trip.memberMemberId)
                val expenseDraftId = createDraft(trip.tripId, trip.memberMemberId, """{"name": "식사"}""")
                jdbc.update(
                    """UPDATE expense_draft SET items = '[{"name": "파스타", "amount": "30.00", "discount_amount": null, "trip_member_ids": []}]'::jsonb WHERE id = ?""",
                    expenseDraftId,
                )

                // when
                val response = get("${draftsPath(trip.tripId)}/$expenseDraftId", accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    (body(response)["data"] as Map<*, *>)["items"] shouldBe
                        listOf(
                            mapOf(
                                "name" to "파스타",
                                "originalName" to null,
                                "amount" to "30.00",
                                "discountAmount" to null,
                                "tripMemberIds" to emptyList<Any>(),
                            ),
                        )
                }
            }

            test("다른 참여자의 지출 임시저장본이면 404, 지출 임시저장본 ID가 숫자가 아니면 400을 반환한다") {
                // given
                val trip = createTrip()
                val expenseDraftId = createDraft(trip.tripId, trip.memberMemberId, """{"name": "식사"}""")

                // when
                val others = get("${draftsPath(trip.tripId)}/$expenseDraftId", accessToken(trip.adminMemberId))
                val wrongId = get("${draftsPath(trip.tripId)}/wrong", accessToken(trip.memberMemberId))

                // then
                assertSoftly {
                    others.statusCode() shouldBe 404
                    body(others)["code"] shouldBe "COMMON_NOT_FOUND"
                    wrongId.statusCode() shouldBe 400
                    body(wrongId) shouldBe invalidValueBody("expenseDraftId")
                }
            }
        }

        context("PUT /api/v1/trips/{tripId}/expense-drafts/{expenseDraftId}") {
            test("수정하면 200과 BY_ITEM 분배 방식, 참여자 ID 문자열과 소수점 이하 2자리 금액으로 바꾼 지출 임시저장본을 받고 상세 조회도 같은 값을 준다") {
                // given
                val trip = createTrip()
                val accessToken = accessToken(trip.memberMemberId)
                val expenseDraftId = createDraft(trip.tripId, trip.memberMemberId, """{"name": "식사", "amount": "10.00"}""")
                val requestBody =
                    """
                    {
                      "name": "저녁 식사",
                      "splitType": "BY_ITEM",
                      "currency": "USD",
                      "paidDate": "2026-11-05",
                      "paymentMethod": "CASH",
                      "payerTripMemberId": "${trip.memberId}",
                      "amount": "88.00",
                      "exchangeRate": "1400.00",
                      "exchangeRateSource": "MANUAL",
                      "items": [
                        {"name": "파스타", "originalName": "Pasta", "amount": "30.00"},
                        {"amount": "58.00", "tripMemberIds": ["${trip.memberId}"]}
                      ]
                    }
                    """.trimIndent()

                // when
                val response = send("PUT", "${draftsPath(trip.tripId)}/$expenseDraftId", requestBody, accessToken, null)
                val detail = get("${draftsPath(trip.tripId)}/$expenseDraftId", accessToken)

                // then
                val data = body(response)["data"] as Map<*, *>
                assertSoftly {
                    response.statusCode() shouldBe 200
                    data - "savedAt" shouldBe
                        mapOf(
                            "expenseDraftId" to expenseDraftId.toString(),
                            "tripId" to trip.tripId.toString(),
                            "name" to "저녁 식사",
                            "splitType" to "BY_ITEM",
                            "currency" to "USD",
                            "paidDate" to "2026-11-05",
                            "paymentMethod" to "CASH",
                            "payerTripMemberId" to trip.memberId.toString(),
                            "amount" to "88.00",
                            "discountAmount" to null,
                            "exchangeRate" to "1400.00",
                            "exchangeRateSource" to "MANUAL",
                            "exchangeRateProvider" to null,
                            "exchangeRateBaseDate" to null,
                            "tripMemberIds" to emptyList<Any>(),
                            "items" to
                                listOf(
                                    mapOf(
                                        "name" to "파스타",
                                        "originalName" to "Pasta",
                                        "amount" to "30.00",
                                        "discountAmount" to null,
                                        "tripMemberIds" to emptyList<Any>(),
                                    ),
                                    mapOf(
                                        "name" to null,
                                        "originalName" to null,
                                        "amount" to "58.00",
                                        "discountAmount" to null,
                                        "tripMemberIds" to listOf(trip.memberId.toString()),
                                    ),
                                ),
                        )
                    detail.statusCode() shouldBe 200
                    body(detail) shouldBe body(response)
                }
            }

            test("이미 지운 지출 임시저장본을 수정하면 404를 반환하고 새로 만들지 않는다") {
                // given
                val trip = createTrip()
                val accessToken = accessToken(trip.memberMemberId)
                val expenseDraftId = createDraft(trip.tripId, trip.memberMemberId, """{"name": "식사"}""")
                send("DELETE", "${draftsPath(trip.tripId)}/$expenseDraftId", null, accessToken, null)

                // when
                val response = send("PUT", "${draftsPath(trip.tripId)}/$expenseDraftId", """{"name": "식사"}""", accessToken, null)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 404
                    findDraftIds(trip.tripId) shouldBe emptyList()
                }
            }

            test("명세에 없는 필드나 지출명 없이 수정하면 400을 반환하고 저장한 값을 바꾸지 않는다") {
                // given
                val trip = createTrip()
                val accessToken = accessToken(trip.memberMemberId)
                val expenseDraftId = createDraft(trip.tripId, trip.memberMemberId, """{"name": "식사", "amount": "88.00"}""")
                val path = "${draftsPath(trip.tripId)}/$expenseDraftId"
                val before = body(get(path, accessToken))

                // when
                val unknownField = send("PUT", path, """{"name": "저녁 식사", "memo": "메모"}""", accessToken, null)
                val missingName = send("PUT", path, """{"amount": "90.00"}""", accessToken, null)

                // then
                assertSoftly {
                    unknownField.statusCode() shouldBe 400
                    body(unknownField) shouldBe errorBody("COMMON_INVALID_REQUEST", "요청이 올바르지 않습니다.")
                    missingName.statusCode() shouldBe 400
                    body(missingName)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    body(get(path, accessToken)) shouldBe before
                }
            }
        }

        context("DELETE /api/v1/trips/{tripId}/expense-drafts/{expenseDraftId}") {
            test("지우면 204를 반환하고 다시 지우면 404를 반환한다") {
                // given
                val trip = createTrip()
                val accessToken = accessToken(trip.memberMemberId)
                val expenseDraftId = createDraft(trip.tripId, trip.memberMemberId, """{"name": "식사"}""")

                // when
                val first = send("DELETE", "${draftsPath(trip.tripId)}/$expenseDraftId", null, accessToken, null)
                val second = send("DELETE", "${draftsPath(trip.tripId)}/$expenseDraftId", null, accessToken, null)

                // then
                assertSoftly {
                    first.statusCode() shouldBe 204
                    first.body() shouldBe ""
                    second.statusCode() shouldBe 404
                    findDraftIds(trip.tripId) shouldBe emptyList()
                }
            }

            test("지출 임시저장본 ID가 숫자가 아니면 400, 다른 참여자의 지출 임시저장본이면 404를 반환하고 지출 임시저장본을 남긴다") {
                // given
                val trip = createTrip()
                val expenseDraftId = createDraft(trip.tripId, trip.memberMemberId, """{"name": "식사"}""")

                // when
                val wrongId = send("DELETE", "${draftsPath(trip.tripId)}/wrong", null, accessToken(trip.memberMemberId), null)
                val others = send("DELETE", "${draftsPath(trip.tripId)}/$expenseDraftId", null, accessToken(trip.adminMemberId), null)

                // then
                assertSoftly {
                    wrongId.statusCode() shouldBe 400
                    body(wrongId) shouldBe invalidValueBody("expenseDraftId")
                    others.statusCode() shouldBe 404
                    findDraftIds(trip.tripId) shouldBe listOf(expenseDraftId)
                }
            }
        }
    }

    private fun draftsPath(tripId: Long): String = "/api/v1/trips/$tripId/expense-drafts"

    private fun createDraft(
        tripId: Long,
        memberId: Long,
        requestBody: String,
    ): Long {
        val response = send("POST", draftsPath(tripId), requestBody, accessToken(memberId), UUID.randomUUID().toString())
        check(response.statusCode() == 201) { response.body() }
        return ((body(response)["data"] as Map<*, *>)["expenseDraftId"] as String).toLong()
    }

    private fun createTrip(status: String = "CONFIRMED"): TripFixture {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 3, ?::trip_status, ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    status,
                    key.toString().replace("-", "").take(20),
                    key,
                ),
            )
        tripIds.add(tripId)
        val adminMemberId = createMember()
        val memberMemberId = createMember()
        addTripMember(tripId, adminMemberId, "민지", "ADMIN")
        return TripFixture(
            tripId = tripId,
            adminMemberId = adminMemberId,
            memberMemberId = memberMemberId,
            memberId = addTripMember(tripId, memberMemberId, "지훈", "MEMBER"),
        )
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

    private fun addTripMember(
        tripId: Long,
        memberId: Long,
        tripNickname: String,
        role: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?::trip_member_role, 'MEMBER'::trip_member_status, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                memberId,
                tripNickname,
                role,
            ),
        )

    private fun findDraftIds(tripId: Long): List<Long> =
        jdbc.queryForList("SELECT id FROM expense_draft WHERE trip_id = ?", Long::class.java, tripId).map { checkNotNull(it) }

    private fun accessToken(memberId: Long): String = authTokenCreator.createMemberTokens(memberId).accessToken

    private fun get(
        path: String,
        token: String,
    ): HttpResponse<String> = send("GET", path, null, token, null)

    private fun send(
        method: String,
        path: String,
        requestBody: String?,
        token: String?,
        idempotencyKey: String?,
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder(URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}$path"))
                .method(method, requestBody?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody())
        if (requestBody != null) {
            request.header("Content-Type", "application/json")
        }
        if (token != null) {
            request.header("Authorization", "Bearer $token")
        }
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey)
        }
        return httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun body(response: HttpResponse<String>): Map<*, *> = jsonMapper.readValue(response.body(), Map::class.java)

    private fun errorBody(
        code: String,
        message: String,
    ): Map<String, Any?> = mapOf("code" to code, "message" to message, "errors" to null)

    /** 형식이 맞지 않아 숫자로 바꾸지 못한 요청 값의 오류 본문입니다. */
    private fun invalidValueBody(field: String): Map<String, Any?> =
        mapOf(
            "code" to "COMMON_INVALID_REQUEST",
            "message" to "요청이 올바르지 않습니다.",
            "errors" to listOf(mapOf("field" to field, "reason" to "허용되지 않는 값입니다.")),
        )

    private data class TripFixture(
        val tripId: Long,
        val adminMemberId: Long,
        val memberMemberId: Long,
        val memberId: Long,
    )

    companion object {
        private val OPTIONAL_FIELDS =
            listOf(
                "splitType",
                "currency",
                "paidDate",
                "paymentMethod",
                "payerTripMemberId",
                "amount",
                "discountAmount",
                "exchangeRate",
                "exchangeRateSource",
                "exchangeRateProvider",
                "exchangeRateBaseDate",
                "tripMemberIds",
                "items",
            )
    }
}
