package com.ject.external.expo

import com.ject.support.ExpoPushServerFixture
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.micrometer.observation.ObservationRegistry
import tools.jackson.databind.json.JsonMapper
import java.time.Duration

class ExpoPushClientTest :
    FunSpec({
        val jsonMapper = JsonMapper.builder().build()
        lateinit var server: ExpoPushServerFixture

        fun client(
            accessToken: String = "expo-access-token",
            observationRegistry: ObservationRegistry = ObservationRegistry.NOOP,
        ) = ExpoPushClient(
            ExpoPushProperties(
                enabled = true,
                accessToken = accessToken,
                baseUrl = server.baseUrl,
                connectTimeout = Duration.ofSeconds(2),
                readTimeout = Duration.ofSeconds(5),
                retryDelays = emptyList(),
            ),
            observationRegistry,
        )

        beforeTest { server = ExpoPushServerFixture() }

        afterTest { server.close() }

        test("접근 토큰과 메시지 배열을 발송 경로로 보내고 메시지 순서대로 티켓 ID나 오류 코드를 반환한다") {
            // given
            server.respond(
                200,
                """
                {"data":[
                  {"status":"ok","id":"ticket-1"},
                  {"status":"error","message":"not registered","details":{"error":"DeviceNotRegistered"}},
                  {"status":"error","message":"unknown"}
                ]}
                """.trimIndent(),
            )
            val messages =
                listOf("a", "b", "c").map {
                    ExpoPushMessage(to = "ExponentPushToken[$it]", body = "[도쿄 여행] 정산이 취소됐어요.", data = mapOf("tripId" to "10"))
                }

            // when
            val tickets = client().send(messages)

            // then
            val request = server.requests.single()
            assertSoftly {
                tickets shouldBe
                    listOf(
                        ExpoPushTicket(id = "ticket-1", error = null),
                        ExpoPushTicket(id = null, error = "DeviceNotRegistered", message = "not registered"),
                        ExpoPushTicket(id = null, error = "Unknown", message = "unknown"),
                    )
                request.path shouldBe "/--/api/v2/push/send"
                request.authorization shouldBe "Bearer expo-access-token"
                jsonMapper.readValue(request.body, List::class.java).first() shouldBe
                    mapOf("to" to "ExponentPushToken[a]", "body" to "[도쿄 여행] 정산이 취소됐어요.", "data" to mapOf("tripId" to "10"))
            }
        }

        test("접근 토큰이 비어 있으면 인증 헤더 없이 보낸다") {
            // given
            server.respond(200, """{"data":[{"status":"ok","id":"ticket-1"}]}""")

            // when
            client(accessToken = "").send(listOf(ExpoPushMessage("ExponentPushToken[a]", "본문", emptyMap())))

            // then
            server.requests.single().authorization shouldBe null
        }

        test("티켓 수가 메시지 수와 다르면 INVALID_RESPONSE로 던진다") {
            // given
            server.respond(200, """{"data":[]}""")

            // when
            val exception =
                shouldThrow<ExpoPushException> { client().send(listOf(ExpoPushMessage("ExponentPushToken[a]", "본문", emptyMap()))) }

            // then
            exception.reason shouldBe ExpoPushFailureReason.INVALID_RESPONSE
        }

        test("티켓 ID들을 영수증 경로로 보내고 받은 영수증만 티켓 ID별로 반환한다") {
            // given
            server.respond(
                200,
                """{"data":{"ticket-1":{"status":"ok"},"ticket-2":{"status":"error","details":{"error":"DeviceNotRegistered"}}}}""",
            )

            // when
            val receipts = client().getReceipts(listOf("ticket-1", "ticket-2", "ticket-3"))

            // then
            assertSoftly {
                receipts shouldBe
                    mapOf("ticket-1" to ExpoPushReceipt(error = null), "ticket-2" to ExpoPushReceipt(error = "DeviceNotRegistered"))
                server.requests.single().path shouldBe "/--/api/v2/push/getReceipts"
                jsonMapper.readValue(server.requests.single().body, Map::class.java) shouldBe
                    mapOf("ids" to listOf("ticket-1", "ticket-2", "ticket-3"))
            }
        }

        test("실패한 영수증의 설명은 푸시 토큰을 가리고 한 줄로 반환한다") {
            // given
            val deviceToken = "a1".repeat(32)
            server.respond(
                200,
                """{"data":{"ticket-1":{"status":"error","message":"BadDeviceToken\nExponentPushToken[a] $deviceToken","details":{"error":"DeveloperError"}}}}""",
            )

            // when
            val receipts = client().getReceipts(listOf("ticket-1"))

            // then
            receipts shouldBe mapOf("ticket-1" to ExpoPushReceipt("DeveloperError", "BadDeviceToken <token> <token>"))
        }

        test("요청하면 호출 결과를 http.client.requests 지표로 남긴다") {
            // given
            val meterRegistry = SimpleMeterRegistry()
            val observationRegistry = ObservationRegistry.create()
            observationRegistry.observationConfig().observationHandler(DefaultMeterObservationHandler(meterRegistry))
            server.respond(200, """{"data":{}}""")

            // when
            client(observationRegistry = observationRegistry).getReceipts(listOf("ticket-1"))

            // then
            val timer = meterRegistry.get("http.client.requests").timer()
            assertSoftly {
                timer.count() shouldBe 1
                timer.id.getTag("status") shouldBe "200"
                timer.id.getTag("uri") shouldBe "/--/api/v2/push/getReceipts"
            }
        }

        context("요청 전체가 실패하면 HTTP 상태와 다시 보낼 수 있는지를 담아 던진다") {
            listOf(429 to true, 503 to true, 400 to false, 401 to false).forEach { (status, isRetryable) ->
                test("$status 응답은 다시 보낼 수 있는지가 $isRetryable 이다") {
                    // given
                    server.respond(status, """{"errors":[{"code":"ERROR","message":"error"}]}""")

                    // when
                    val exception =
                        shouldThrow<ExpoPushException> { client().send(listOf(ExpoPushMessage("ExponentPushToken[a]", "본문", emptyMap()))) }

                    // then
                    assertSoftly {
                        exception.reason shouldBe ExpoPushFailureReason.HTTP_ERROR
                        exception.statusCode shouldBe status
                        exception.errorCode shouldBe "ERROR"
                        exception.isRetryable shouldBe isRetryable
                    }
                }
            }
        }
    })
