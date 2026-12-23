package com.ject.module.notification.infra.client

import com.ject.external.expo.ExpoPushClient
import com.ject.external.expo.ExpoPushProperties
import com.ject.module.notification.usecase.port.PushMessage
import com.ject.module.notification.usecase.port.PushReceiptResult
import com.ject.module.notification.usecase.port.PushTicketResult
import com.ject.support.ExpoPushServerFixture
import io.kotest.assertions.assertSoftly
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import tools.jackson.databind.json.JsonMapper
import java.time.Duration

class ExpoPushSendAdapterTest :
    FunSpec({
        val jsonMapper = JsonMapper.builder().build()
        lateinit var server: ExpoPushServerFixture

        fun adapter() =
            ExpoPushSendAdapter(
                ExpoPushClient(
                    ExpoPushProperties(
                        enabled = true,
                        accessToken = "",
                        baseUrl = server.baseUrl,
                        connectTimeout = Duration.ofSeconds(2),
                        readTimeout = Duration.ofSeconds(5),
                        retryDelays = RETRY_DELAYS,
                    ),
                ),
                RETRY_DELAYS,
            )

        fun message(token: String) = PushMessage("ExponentPushToken[$token]", "본문", mapOf("type" to "SETTLEMENT_CANCELED"))

        fun okTickets(count: Int) = """{"data":[${(1..count).joinToString(",") { """{"status":"ok","id":"ticket-$it"}""" }}]}"""

        beforeTest { server = ExpoPushServerFixture() }

        afterTest { server.close() }

        test("503 응답 뒤 다시 보낸 요청이 성공하면 그 티켓을 한 번만 반환한다") {
            // given
            server.respond(503, "{}")
            server.respond(200, okTickets(1))

            // when
            val tickets = adapter().send(listOf(message("a")))

            // then
            assertSoftly {
                tickets shouldBe listOf(PushTicketResult("ExponentPushToken[a]", "ticket-1", null, isDeviceNotRegistered = false))
                server.requests shouldHaveSize 2
            }
        }

        test("429와 5xx가 계속되면 정해진 횟수만 다시 보내고 그 메시지는 결과에서 뺀다") {
            // given
            server.respond(429, "{}")
            server.respond(500, "{}")
            server.respond(502, "{}")

            // when
            val tickets = adapter().send(listOf(message("a")))

            // then
            assertSoftly {
                tickets shouldBe emptyList()
                server.requests shouldHaveSize RETRY_DELAYS.size + 1
            }
        }

        test("그 밖의 4xx는 다시 보내지 않는다") {
            // given
            server.respond(400, "{}")

            // when
            val tickets = adapter().send(listOf(message("a")))

            // then
            assertSoftly {
                tickets shouldBe emptyList()
                server.requests shouldHaveSize 1
            }
        }

        test("메시지를 100건씩 나눠 보내고 DeviceNotRegistered 티켓을 표시한다") {
            // given
            server.respond(200, okTickets(100))
            server.respond(200, """{"data":[{"status":"error","details":{"error":"DeviceNotRegistered"}}]}""")
            val messages = (1..101).map { message("$it") }

            // when
            val tickets = adapter().send(messages)

            // then
            assertSoftly {
                server.requests.map { jsonMapper.readValue(it.body, List::class.java).size } shouldBe listOf(100, 1)
                tickets shouldHaveSize 101
                tickets.last() shouldBe
                    PushTicketResult("ExponentPushToken[101]", null, "DeviceNotRegistered", isDeviceNotRegistered = true)
            }
        }

        test("영수증은 1,000건씩 나눠 조회하고 DeviceNotRegistered 영수증을 표시한다") {
            // given
            server.respond(200, """{"data":{"ticket-1":{"status":"error","details":{"error":"DeviceNotRegistered"}}}}""")
            server.respond(
                200,
                """{"data":{"ticket-1001":{"status":"error","message":"BadDeviceToken","details":{"error":"DeveloperError"}}}}""",
            )
            val ticketIds = (1..1_001).map { "ticket-$it" }

            // when
            val receipts = adapter().getReceipts(ticketIds)

            // then
            assertSoftly {
                server.requests.map { (jsonMapper.readValue(it.body, Map::class.java)["ids"] as List<*>).size } shouldBe listOf(1_000, 1)
                receipts shouldBe
                    mapOf(
                        "ticket-1" to PushReceiptResult("DeviceNotRegistered", isDeviceNotRegistered = true),
                        "ticket-1001" to PushReceiptResult("DeveloperError", isDeviceNotRegistered = false, message = "BadDeviceToken"),
                    )
            }
        }
    }) {
    companion object {
        private val RETRY_DELAYS = listOf(Duration.ofMillis(10), Duration.ofMillis(20))
    }
}
