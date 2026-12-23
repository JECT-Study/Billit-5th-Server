package com.ject.module.exchangerate.presentation

import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.module.exchangerate.usecase.port.ReferenceRateProviderPort
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mockingDetails
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.env.Environment
import org.springframework.test.context.bean.override.mockito.MockitoBean
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ReferenceExchangeRateControllerTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var environment: Environment

    @Autowired
    private lateinit var jsonMapper: JsonMapper

    @Autowired
    private lateinit var authTokenCreator: AuthTokenCreator

    @MockitoBean
    private lateinit var referenceRateProviderPort: ReferenceRateProviderPort

    private val httpClient = HttpClient.newHttpClient()
    private val memberIds = mutableListOf<Long>()
    private val provider = "ECB"
    private val today: LocalDate = LocalDate.now(ZoneId.of("Asia/Seoul"))

    init {
        beforeEach {
            doReturn(provider).`when`(referenceRateProviderPort).provider
        }

        afterEach {
            jdbc.update("DELETE FROM reference_exchange_rate WHERE provider = ?", provider)
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM login_history WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
        }

        context("GET /api/v1/reference-exchange-rates") {
            test("결제일에 고시된 환율을 200으로 반환하고 환율은 소수점 셋째 자리에서 반올림한 2자리 문자열이다") {
                // given
                val paidDate = today.minusDays(10)
                insertRate("JPY", paidDate, "9.0909")

                // when
                val response = get("JPY", paidDate.toString(), accessToken())

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to mapOf("currency" to "JPY", "rate" to "9.09", "provider" to "ECB", "baseDate" to paidDate.toString()),
                        )
                    fetchCount() shouldBe 0
                }
            }

            test("결제일에 고시된 환율이 없으면 결제일보다 늦지 않은 가장 최근 기준일의 환율과 실제 기준일을 반환한다") {
                // given
                val paidDate = today.minusDays(10)
                insertRate("USD", paidDate.minusDays(4), "1350.00")
                insertRate("USD", paidDate.minusDays(2), "1358.73")
                insertRate("USD", paidDate.plusDays(1), "1400.00")

                // when
                val response = get("USD", paidDate.toString(), accessToken())

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    (body(response)["data"] as Map<*, *>)["baseDate"] shouldBe paidDate.minusDays(2).toString()
                    (body(response)["data"] as Map<*, *>)["rate"] shouldBe "1358.73"
                    fetchCount() shouldBe 0
                }
            }

            test("기준일이 결제일의 7일 전이면 반환하고 8일 전이면 404 EXCHANGE_RATE_NOT_PUBLISHED를 반환한다") {
                // given
                val paidDate = today.minusDays(10)
                insertRate("JPY", paidDate.minusDays(7), "9.0909")
                insertRate("EUR", paidDate.minusDays(8), "1500.00")
                val token = accessToken()

                // when
                val withinRange = get("JPY", paidDate.toString(), token)
                val outOfRange = get("EUR", paidDate.toString(), token)

                // then
                assertSoftly {
                    withinRange.statusCode() shouldBe 200
                    (body(withinRange)["data"] as Map<*, *>)["baseDate"] shouldBe paidDate.minusDays(7).toString()
                    outOfRange.statusCode() shouldBe 404
                    body(outOfRange)["code"] shouldBe "EXCHANGE_RATE_NOT_PUBLISHED"
                    fetchCount() shouldBe 0
                }
            }

            test("결제일보다 늦은 기준일의 행만 있으면 404 EXCHANGE_RATE_NOT_PUBLISHED를 반환하고 고시 기관을 호출하지 않는다") {
                // given
                val paidDate = today.minusDays(10)
                insertRate("JPY", paidDate.plusDays(1), "9.0909")

                // when
                val response = get("JPY", paidDate.toString(), accessToken())

                // then
                assertSoftly {
                    response.statusCode() shouldBe 404
                    body(response)["code"] shouldBe "EXCHANGE_RATE_NOT_PUBLISHED"
                    fetchCount() shouldBe 0
                }
            }

            test("다른 통화의 행만 있으면 404 EXCHANGE_RATE_NOT_PUBLISHED를 반환한다") {
                // given
                val paidDate = today.minusDays(10)
                insertRate("USD", paidDate, "1358.73")

                // when
                val response = get("JPY", paidDate.toString(), accessToken())

                // then
                assertSoftly {
                    response.statusCode() shouldBe 404
                    body(response)["code"] shouldBe "EXCHANGE_RATE_NOT_PUBLISHED"
                }
            }

            test("currency가 KRW이면 고시 기관을 호출하지 않고 400 COMMON_INVALID_REQUEST를 반환한다") {
                // when
                val response = get("KRW", today.minusDays(10).toString(), accessToken())

                // then
                assertSoftly {
                    response.statusCode() shouldBe 400
                    body(response)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    body(response)["errors"] shouldBe listOf(mapOf("field" to "currency", "reason" to "허용되지 않는 값입니다."))
                    fetchCount() shouldBe 0
                }
            }

            test("미래 날짜의 결제일은 400 COMMON_INVALID_REQUEST를 반환하고 고시 기관을 호출하지 않는다") {
                // when
                val response = get("JPY", LocalDate.now(ZoneOffset.ofHours(14)).plusDays(1).toString(), accessToken())

                // then
                assertSoftly {
                    response.statusCode() shouldBe 400
                    body(response)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    fetchCount() shouldBe 0
                }
            }

            listOf(
                "지원하지 않는 통화" to "currency=GBP&paidDate=2026-11-05",
                "소문자 통화" to "currency=jpy&paidDate=2026-11-05",
                "통화 누락" to "paidDate=2026-11-05",
                "결제일 누락" to "currency=JPY",
                "자릿수가 모자란 결제일" to "currency=JPY&paidDate=2026-1-5",
                "없는 날짜인 결제일" to "currency=JPY&paidDate=2026-02-30",
            ).forEach { (name, query) ->
                test("$name 요청은 400 COMMON_INVALID_REQUEST를 반환한다") {
                    // when
                    val response = request(query, accessToken())

                    // then
                    assertSoftly {
                        response.statusCode() shouldBe 400
                        body(response)["code"] shouldBe "COMMON_INVALID_REQUEST"
                    }
                }
            }

            test("인증 정보가 없으면 401을 반환한다") {
                // when
                val response = request("currency=JPY&paidDate=${today.minusDays(10)}", null)

                // then
                response.statusCode() shouldBe 401
            }

            test("가입 전용 토큰으로는 요청할 수 없다") {
                // given
                val registrationToken = authTokenCreator.createRegistrationToken(createMember(), Instant.now())

                // when
                val response = request("currency=JPY&paidDate=${today.minusDays(10)}", registrationToken)

                // then
                assertSoftly {
                    (response.statusCode() in listOf(401, 403)) shouldBe true
                    fetchCount() shouldBe 0
                }
            }
        }
    }

    private fun insertRate(
        currency: String,
        baseDate: LocalDate,
        rate: String,
    ) {
        jdbc.update(
            "INSERT INTO reference_exchange_rate (provider, currency, base_date, rate, created_at) VALUES (?, ?, ?, ?, now())",
            provider,
            currency,
            baseDate,
            BigDecimal(rate),
        )
    }

    private fun fetchCount(): Int = mockingDetails(referenceRateProviderPort).invocations.count { it.method.name == "fetch" }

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

    private fun accessToken(): String = authTokenCreator.createMemberTokens(createMember()).accessToken

    private fun get(
        currency: String,
        paidDate: String,
        token: String?,
    ): HttpResponse<String> = request("currency=$currency&paidDate=$paidDate", token)

    private fun request(
        query: String,
        token: String?,
    ): HttpResponse<String> {
        val builder =
            HttpRequest
                .newBuilder(
                    URI.create(
                        "http://localhost:${environment.getRequiredProperty("local.server.port")}/api/v1/reference-exchange-rates?$query",
                    ),
                ).GET()
        if (token != null) {
            builder.header("Authorization", "Bearer $token")
        }
        return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun body(response: HttpResponse<String>): Map<*, *> = jsonMapper.readValue(response.body(), Map::class.java)
}
