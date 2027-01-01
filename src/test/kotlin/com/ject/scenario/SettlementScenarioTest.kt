package com.ject.scenario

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

/**
 * 정산의 핵심 사용자 흐름을 HTTP API만으로 실행합니다.
 *
 * 가입은 시나리오에서 제외하므로 가입을 마친 회원과 토큰만 직접 준비합니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SettlementScenarioTest : IntegrationTestSupport() {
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
            tripIds.forEach(::deleteTrip)
            tripIds.clear()
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM login_history WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
        }

        test("각자 결제한 지출로 정산을 확정하면 보낼 사람과 금액이 정산서에 담기고, 수령인이 모두 확인하면 정산이 완료된다") {
            // given
            val trip = createConfirmedTrip()
            val hotel = recordExpense(trip, trip.minji, "숙소", "90000.00", listOf(trip.minjiId, trip.jihunId, trip.seoyeonId))
            val dinner = recordExpense(trip, trip.jihun, "저녁", "30000.00", listOf(trip.minjiId, trip.jihunId))

            // when
            val settlement = confirmSettlement(trip, listOf(hotel, dinner))
            val settlementId = settlement.text("settlementId")
            val jihunStatement = data(get("/api/v1/me/settlement-statements/$settlementId", trip.jihun))
            val minjiStatement = data(get("/api/v1/me/settlement-statements/$settlementId", trip.minji))
            val receipts =
                settlement.objects("transfers").map { transfer ->
                    data(confirmReceipt(trip, settlementId, transfer.text("transferId")))
                }
            val completed = data(get("/api/v1/trips/${trip.id}/settlements/$settlementId", trip.minji))

            // then
            assertSoftly {
                settlement.text("status") shouldBe "IN_PROGRESS"
                // 개인 정산서에는 조회한 참여자가 보내거나 받을 송금과 그 참여자의 잔액만 담깁니다.
                jihunStatement.transferAmounts() shouldBe listOf(Triple(trip.jihunId, trip.minjiId, "15000.00"))
                jihunStatement.balanceAmounts() shouldBe listOf(trip.jihunId to "-15000.00")
                minjiStatement.transferAmounts().toSet() shouldBe
                    setOf(
                        Triple(trip.jihunId, trip.minjiId, "15000.00"),
                        Triple(trip.seoyeonId, trip.minjiId, "30000.00"),
                    )
                minjiStatement.balanceAmounts() shouldBe listOf(trip.minjiId to "45000.00")
                receipts.map { it.text("status") } shouldBe listOf("IN_PROGRESS", "COMPLETED")
                completed.text("status") shouldBe "COMPLETED"
            }
        }

        test("수정 중인 지출이 있으면 정산 준비를 통째로 거절하고, 준비에 담긴 지출은 취소하기 전까지 고치거나 지울 수 없다") {
            // given
            val trip = createConfirmedTrip()
            val hotel = recordExpense(trip, trip.minji, "숙소", "90000.00", listOf(trip.minjiId, trip.jihunId))
            val dinner = recordExpense(trip, trip.minji, "저녁", "30000.00", listOf(trip.minjiId, trip.jihunId))
            val hotelPath = "/api/v1/trips/${trip.id}/expenses/$hotel"
            val dinnerPath = "/api/v1/trips/${trip.id}/expenses/$dinner"
            val editing = data(send("POST", "$hotelPath/edit-lock", trip.minji)).text("lockToken")

            // when
            val rejected = startPreparation(trip, listOf(hotel, dinner))
            // 통째로 거절했다면 수정 중이 아니던 지출도 점유하지 않아 수정 잠금을 얻을 수 있습니다.
            val otherExpenseLock = send("POST", "$dinnerPath/edit-lock", trip.minji)
            send("DELETE", "$dinnerPath/edit-lock", trip.minji, lockToken = data(otherExpenseLock).text("lockToken")).expect(204)
            send("DELETE", "$hotelPath/edit-lock", trip.minji, lockToken = editing).expect(204)

            val started = startPreparation(trip, listOf(hotel, dinner))
            val preparation = data(started)
            val editDuringPreparation = send("POST", "$hotelPath/edit-lock", trip.minji)
            val deleteDuringPreparation = send("DELETE", hotelPath, trip.minji)

            val canceled =
                send(
                    "DELETE",
                    "/api/v1/trips/${trip.id}/settlements/${preparation.text("settlementId")}/preparation",
                    trip.minji,
                    lockToken = preparation.text("lockToken"),
                )
            val deleteAfterCancel = send("DELETE", hotelPath, trip.minji)

            // then
            assertSoftly {
                rejected.statusAndCode() shouldBe (409 to "SETTLEMENT_EXPENSE_UNAVAILABLE")
                otherExpenseLock.statusCode() shouldBe 201
                started.statusCode() shouldBe 201
                editDuringPreparation.statusAndCode() shouldBe (409 to "EXPENSE_SETTLEMENT_LOCKED")
                deleteDuringPreparation.statusAndCode() shouldBe (409 to "EXPENSE_SETTLEMENT_LOCKED")
                canceled.statusCode() shouldBe 204
                deleteAfterCancel.statusCode() shouldBe 204
            }
        }

        test("송금인이 여행을 나가고 탈퇴해도 수령인의 정산 금액은 그대로이고 상대 이름만 바뀌며 수령을 확인할 수 있다") {
            // given
            val trip = createConfirmedTrip()
            val hotel = recordExpense(trip, trip.minji, "숙소", "90000.00", listOf(trip.minjiId, trip.jihunId, trip.seoyeonId))
            val dinner = recordExpense(trip, trip.jihun, "저녁", "30000.00", listOf(trip.minjiId, trip.jihunId))
            val settlementId = confirmSettlement(trip, listOf(hotel, dinner)).text("settlementId")
            val statementPath = "/api/v1/me/settlement-statements/$settlementId"
            val before = data(get(statementPath, trip.minji))

            // when
            send("POST", "/api/v1/trips/${trip.id}/leave", trip.jihun).expect(204)
            val afterLeave = data(get(statementPath, trip.minji))
            send("POST", "/api/v1/me/withdrawal", trip.jihun, """{"reasons":[]}""").expect(204)
            val afterWithdrawal = data(get(statementPath, trip.minji))
            val jihunTransferId =
                afterWithdrawal
                    .objects("transfers")
                    .single { it.text("senderTripMemberId") == trip.jihunId }
                    .text("transferId")
            val receipt = confirmReceipt(trip, settlementId, jihunTransferId)

            // then
            assertSoftly {
                before.nicknameOf(trip.jihunId) shouldBe "지훈"
                afterLeave.nicknameOf(trip.jihunId) shouldBe "나간 회원 1"
                afterWithdrawal.nicknameOf(trip.jihunId) shouldBe "탈퇴한 사용자 1"
                listOf(afterLeave, afterWithdrawal).forEach { after ->
                    after["totals"] shouldBe before["totals"]
                    after["balances"] shouldBe before["balances"]
                    after["transfers"] shouldBe before["transfers"]
                    after["expenses"] shouldBe before["expenses"]
                    after.objects("participants").filterNot { it.text("tripMemberId") == trip.jihunId } shouldBe
                        before.objects("participants").filterNot { it.text("tripMemberId") == trip.jihunId }
                }
                receipt.statusCode() shouldBe 200
            }
        }
    }

    /** 관리자 민지, 로그인 참여자 지훈, 비로그인 참여자 서연이 참여한 확정 여행을 만듭니다. */
    private fun createConfirmedTrip(): Trip {
        val minji = signedUpMember()
        val jihun = signedUpMember()
        val created =
            data(
                send(
                    "POST",
                    "/api/v1/trips",
                    minji,
                    """{"name":"도쿄 여행","countryCode":"JP","baseCurrency":"JPY","startDate":"2026-11-05",""" +
                        """"endDate":"2026-11-07","memberCapacity":3,"tripNickname":"민지"}""",
                    idempotencyKey = UUID.randomUUID(),
                ).expect(201),
            )
        val tripId = created.text("tripId")
        tripIds.add(tripId.toLong())

        val inviteCode = data(get("/api/v1/trips/$tripId/invitation", minji)).text("inviteCode")
        send("POST", "/api/v1/trip-memberships", jihun, """{"inviteCode":"$inviteCode","tripNickname":"지훈"}""").expect(201)
        send("POST", "/api/v1/trips/$tripId/guests", minji, """{"tripNickname":"서연"}""").expect(201)
        send("POST", "/api/v1/trips/$tripId/confirm", minji).expect(200)

        val participantIds =
            data(get("/api/v1/trips/$tripId", minji))
                .objects("participants")
                .associate { it.text("tripNickname") to it.text("tripMemberId") }
        return Trip(
            id = tripId,
            minji = minji,
            jihun = jihun,
            minjiId = participantIds.getValue("민지"),
            jihunId = participantIds.getValue("지훈"),
            seoyeonId = participantIds.getValue("서연"),
        )
    }

    /** [token]의 회원이 직접 결제한 원화 지출을 [sharerIds]가 똑같이 나누어 부담하도록 등록합니다. */
    private fun recordExpense(
        trip: Trip,
        token: String,
        name: String,
        amount: String,
        sharerIds: List<String>,
    ): String {
        val payerId = if (token == trip.minji) trip.minjiId else trip.jihunId
        val requestBody =
            jsonMapper.writeValueAsString(
                mapOf(
                    "name" to name,
                    "splitType" to "EQUAL",
                    "currency" to "KRW",
                    "paidDate" to "2026-11-05",
                    "paymentMethod" to "CARD",
                    "payerTripMemberId" to payerId,
                    "amount" to amount,
                    "exchangeRate" to "1.00",
                    "exchangeRateSource" to "MANUAL",
                    "tripMemberIds" to sharerIds,
                ),
            )
        return data(
            send("POST", "/api/v1/trips/${trip.id}/expenses", token, requestBody, idempotencyKey = UUID.randomUUID()).expect(201),
        ).text("expenseId")
    }

    private fun startPreparation(
        trip: Trip,
        expenseIds: List<String>,
    ): HttpResponse<String> =
        send(
            "POST",
            "/api/v1/trips/${trip.id}/settlements",
            trip.minji,
            jsonMapper.writeValueAsString(mapOf("expenseIds" to expenseIds)),
        )

    /** 관리자가 지출을 골라 원화 통합으로 미리본 뒤 확정하고, 확정 응답을 반환합니다. */
    private fun confirmSettlement(
        trip: Trip,
        expenseIds: List<String>,
    ): Map<*, *> {
        val preparation = data(startPreparation(trip, expenseIds).expect(201))
        val path = "/api/v1/trips/${trip.id}/settlements/${preparation.text("settlementId")}"
        val lockToken = preparation.text("lockToken")
        val requestBody = """{"settlementMethod":"KRW_UNIFIED"}"""
        send("POST", "$path/previews", trip.minji, requestBody, lockToken = lockToken).expect(200)
        return data(send("POST", "$path/confirm", trip.minji, requestBody, lockToken = lockToken).expect(200))
    }

    private fun confirmReceipt(
        trip: Trip,
        settlementId: String,
        transferId: String,
    ): HttpResponse<String> =
        send("POST", "/api/v1/trips/${trip.id}/settlements/$settlementId/transfers/$transferId/receipt-confirmation", trip.minji)

    /** 가입을 마친 회원을 만들고 Access Token을 반환합니다. */
    private fun signedUpMember(): String {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, created_at, updated_at) VALUES ('GOOGLE', 'ACTIVE', now(), now()) RETURNING id",
                    Long::class.java,
                ),
            )
        memberIds.add(id)
        return authTokenCreator.createMemberTokens(id).accessToken
    }

    private fun get(
        path: String,
        token: String,
    ): HttpResponse<String> = send("GET", path, token).expect(200)

    private fun send(
        method: String,
        path: String,
        token: String,
        requestBody: String? = null,
        idempotencyKey: UUID? = null,
        lockToken: String? = null,
    ): HttpResponse<String> {
        val publisher = requestBody?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody()
        val builder =
            HttpRequest
                .newBuilder(URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}$path"))
                .header("Authorization", "Bearer $token")
                .method(method, publisher)
        requestBody?.let { builder.header("Content-Type", "application/json") }
        idempotencyKey?.let { builder.header("Idempotency-Key", it.toString()) }
        lockToken?.let { builder.header("X-Lock-Token", it) }
        return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    /** 다음 단계의 전제가 되는 응답 상태를 확인합니다. 실패하면 어느 요청이 왜 거절됐는지 남깁니다. */
    private fun HttpResponse<String>.expect(status: Int): HttpResponse<String> {
        check(statusCode() == status) { "${request().method()} ${request().uri().path}: ${statusCode()} ${body()}" }
        return this
    }

    private fun HttpResponse<String>.statusAndCode(): Pair<Int, Any?> =
        statusCode() to jsonMapper.readValue(body(), Map::class.java)["code"]

    private fun data(response: HttpResponse<String>): Map<*, *> =
        jsonMapper.readValue(response.body(), Map::class.java)["data"] as Map<*, *>

    private fun Map<*, *>.text(key: String): String = this[key] as String

    private fun Map<*, *>.objects(key: String): List<Map<*, *>> = (this[key] as List<*>).map { it as Map<*, *> }

    private fun Map<*, *>.transferAmounts(): List<Triple<String, String, String>> =
        objects("transfers").map { Triple(it.text("senderTripMemberId"), it.text("receiverTripMemberId"), it.text("amount")) }

    private fun Map<*, *>.balanceAmounts(): List<Pair<String, String>> =
        objects("balances").map { it.text("tripMemberId") to it.text("balance") }

    private fun Map<*, *>.nicknameOf(tripMemberId: String): String =
        objects("participants").single { it.text("tripMemberId") == tripMemberId }.text("tripNickname")

    private fun deleteTrip(tripId: Long) {
        jdbc.update("DELETE FROM transfer WHERE trip_id = ?", tripId)
        jdbc.update(
            "DELETE FROM settlement_expense_share WHERE settlement_expense_id IN (SELECT id FROM settlement_expense WHERE trip_id = ?)",
            tripId,
        )
        jdbc.update("DELETE FROM settlement_expense WHERE trip_id = ?", tripId)
        jdbc.update("DELETE FROM expense_share_amount WHERE trip_id = ?", tripId)
        jdbc.update("DELETE FROM expense WHERE trip_id = ?", tripId)
        jdbc.update("DELETE FROM settlement_total WHERE settlement_id IN (SELECT id FROM settlement WHERE trip_id = ?)", tripId)
        jdbc.update("DELETE FROM settlement_balance WHERE settlement_id IN (SELECT id FROM settlement WHERE trip_id = ?)", tripId)
        jdbc.update("DELETE FROM settlement WHERE trip_id = ?", tripId)
        jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", tripId)
        jdbc.update("DELETE FROM trip WHERE id = ?", tripId)
    }

    private data class Trip(
        val id: String,
        val minji: String,
        val jihun: String,
        val minjiId: String,
        val jihunId: String,
        val seoyeonId: String,
    )
}
