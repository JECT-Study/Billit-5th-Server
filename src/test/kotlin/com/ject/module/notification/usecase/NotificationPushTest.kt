package com.ject.module.notification.usecase

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.ject.module.auth.domain.AuthSessionRepository
import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.module.member.domain.MemberRepository
import com.ject.module.member.usecase.WithdrawMemberUseCase
import com.ject.module.notification.domain.NotificationRepository
import com.ject.module.notification.domain.NotificationSettingRepository
import com.ject.module.notification.domain.PushDeviceRepository
import com.ject.module.notification.domain.PushTicketRepository
import com.ject.module.notification.implement.NotificationPushSender
import com.ject.module.notification.implement.ParticipantNameResolver
import com.ject.module.notification.usecase.port.PushMessage
import com.ject.module.notification.usecase.port.PushReceiptResult
import com.ject.module.notification.usecase.port.PushSendPort
import com.ject.module.notification.usecase.port.PushTicketResult
import com.ject.module.trip.domain.TripRepository
import com.ject.support.IntegrationTestSupport
import com.nimbusds.jwt.SignedJWT
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/**
 * 알림을 저장한 뒤 푸시를 보내고 영수증을 확인하는 흐름을 실제 DB로 확인합니다.
 *
 * 푸시 서비스는 메시지를 기록하고 정해 둔 결과를 돌려주는 [PushSendPort] 구현으로 바꿉니다. Expo와의 HTTP 계약은 `ExpoPushSendAdapterTest`에서 확인합니다.
 */
class NotificationPushTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var tripRepository: TripRepository

    @Autowired
    private lateinit var memberRepository: MemberRepository

    @Autowired
    private lateinit var notificationRepository: NotificationRepository

    @Autowired
    private lateinit var notificationSettingRepository: NotificationSettingRepository

    @Autowired
    private lateinit var pushDeviceRepository: PushDeviceRepository

    @Autowired
    private lateinit var pushTicketRepository: PushTicketRepository

    @Autowired
    private lateinit var authSessionRepository: AuthSessionRepository

    @Autowired
    private lateinit var participantNameResolver: ParticipantNameResolver

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var registerPushTokenUseCase: RegisterPushTokenUseCase

    @Autowired
    private lateinit var authTokenCreator: AuthTokenCreator

    @Autowired
    private lateinit var withdrawMemberUseCase: WithdrawMemberUseCase

    private val pushSendPort = RecordingPushSendPort()
    private val tripIds = mutableListOf<Long>()
    private val memberIds = mutableListOf<Long>()

    init {
        afterEach {
            jdbc.update("DELETE FROM push_ticket")
            jdbc.update("DELETE FROM notification")
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM notification_setting WHERE member_id = ?", id)
                jdbc.update("DELETE FROM push_device WHERE member_id = ?", id)
                jdbc.update("DELETE FROM login_history WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
            pushSendPort.reset()
        }

        context("푸시 발송") {
            test("푸시 설정을 켠 회원의 유효한 세션 토큰으로만 알림 문구와 화면 정보를 보내고 접수된 티켓을 저장한다") {
                // given
                val tripId = createTrip()
                val minji = participant(tripId, "민지")
                val jun = participant(tripId, "준")
                val settlementId = insertSettlement(tripId)
                register(minji.memberId, "ExponentPushToken[minji-phone]")
                val revoked = register(minji.memberId, "ExponentPushToken[minji-revoked]")
                jdbc.update("UPDATE auth_session SET revoked_at = now() WHERE id = ?", revoked)
                val expired = register(minji.memberId, "ExponentPushToken[minji-expired]")
                jdbc.update("UPDATE auth_session SET refresh_token_expires_at = now() - INTERVAL '1 second' WHERE id = ?", expired)
                register(jun.memberId, "ExponentPushToken[jun-phone]")
                jdbc.update(
                    "INSERT INTO notification_setting " +
                        "(member_id, is_settlement_push_enabled, is_received_push_enabled, is_expense_push_enabled, updated_at) " +
                        "VALUES (?, false, true, true, now())",
                    jun.memberId,
                )

                val logger = LoggerFactory.getLogger(NotificationPushSender::class.java) as Logger
                val appender = ListAppender<ILoggingEvent>().apply { start() }
                logger.addAppender(appender)

                // when
                try {
                    createNotificationsUseCase().settlementRequested(tripId, settlementId, setOf(minji.tripMemberId, jun.tripMemberId))
                } finally {
                    logger.detachAppender(appender)
                    appender.stop()
                }

                // then
                val logs = appender.list.map { it.formattedMessage }
                logs.size shouldBe 1
                logs.single() shouldStartWith "event=push_sent type=SETTLEMENT_REQUESTED notificationIds=["
                logs.single() shouldEndWith "recipients=2 pushEnabled=1 devices=3 activeDevices=1 accepted=1"
                logs.single() shouldNotContain "ExponentPushToken"
                logs.single() shouldNotContain "정산"
                val notificationId =
                    jdbc.queryForObject("SELECT id FROM notification WHERE member_id = ?", Long::class.java, minji.memberId)
                assertSoftly {
                    pushSendPort.sent shouldBe
                        listOf(
                            PushMessage(
                                pushToken = "ExponentPushToken[minji-phone]",
                                body = "[도쿄 여행] 정산이 확정됐어요. 내 정산서를 확인해 주세요.",
                                data =
                                    mapOf(
                                        "notificationId" to notificationId.toString(),
                                        "type" to "SETTLEMENT_REQUESTED",
                                        "tripId" to tripId.toString(),
                                        "settlementId" to settlementId.toString(),
                                    ),
                            ),
                        )
                    jdbc.queryForObject("SELECT count(*) FROM notification WHERE trip_id = ?", Long::class.java, tripId) shouldBe 2
                    tickets() shouldBe listOf("ticket-ExponentPushToken[minji-phone]" to "ExponentPushToken[minji-phone]")
                }
            }

            test("마케팅 수신 동의 알림은 여행 없이 저장하고, 마케팅 알림이 켜져 있는 회원의 기기로만 여행 정보 없는 푸시를 보낸다") {
                // given
                val enabled = createMember()
                val disabled = createMember()
                jdbc.update("UPDATE member SET marketing_push_agreed_at = now() WHERE id = ?", enabled)
                register(enabled, "ExponentPushToken[enabled-phone]")
                register(disabled, "ExponentPushToken[disabled-phone]")

                // when
                createNotificationsUseCase().marketingAgreed(enabled)
                createNotificationsUseCase().marketingAgreed(disabled)

                // then
                val notificationId =
                    jdbc.queryForObject("SELECT id FROM notification WHERE member_id = ?", Long::class.java, enabled)
                assertSoftly {
                    pushSendPort.sent shouldBe
                        listOf(
                            PushMessage(
                                pushToken = "ExponentPushToken[enabled-phone]",
                                body = "광고성 정보 수신 동의가 처리됐어요.",
                                data = mapOf("notificationId" to notificationId.toString(), "type" to "MARKETING_AGREED"),
                            ),
                        )
                    jdbc.queryForList(
                        "SELECT member_id FROM notification WHERE type = 'MARKETING_AGREED' AND trip_id IS NULL AND settlement_id IS NULL",
                        Long::class.java,
                    ) shouldContainExactlyInAnyOrder listOf(enabled, disabled)
                }
            }

            test("티켓이 DeviceNotRegistered이면 영수증을 기다리지 않고 그 토큰을 지우며 티켓을 저장하지 않는다") {
                // given
                val tripId = createTrip()
                val minji = participant(tripId, "민지")
                val actor = participant(tripId, "준")
                val settlementId = insertSettlement(tripId)
                register(minji.memberId, "ExponentPushToken[uninstalled]")
                pushSendPort.ticketErrors = mapOf("ExponentPushToken[uninstalled]" to "DeviceNotRegistered")

                // when
                createNotificationsUseCase().transferReceived(tripId, settlementId, minji.tripMemberId, actor.tripMemberId)

                // then
                assertSoftly {
                    pushSendPort.sent.single().body shouldBe "[도쿄 여행] 준님이 받았어요를 눌렀어요."
                    devices(minji.memberId) shouldBe emptyList()
                    tickets() shouldBe emptyList()
                }
            }
        }

        test("회원이 탈퇴하면 그 회원의 토큰으로 보내 영수증을 기다리는 티켓도 지운다") {
            // given
            val memberId = createMember()
            val otherMemberId = createMember()
            register(memberId, "ExponentPushToken[withdrawn]")
            register(otherMemberId, "ExponentPushToken[other]")
            insertTicket("ticket-withdrawn", "ExponentPushToken[withdrawn]", Instant.now())
            insertTicket("ticket-other", "ExponentPushToken[other]", Instant.now())

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            tickets() shouldBe listOf("ticket-other" to "ExponentPushToken[other]")
        }

        context("영수증 확인") {
            test("15분이 지난 티켓의 영수증을 확인해 DeviceNotRegistered 토큰을 지우고, 영수증이 없는 티켓은 남기며, 24시간이 지난 티켓은 확인 없이 지운다") {
                // given
                val now = Instant.parse("2026-12-11T06:00:00Z")
                val memberId = createMember()
                register(memberId, "ExponentPushToken[unregistered]")
                register(memberId, "ExponentPushToken[pending]")
                register(memberId, "ExponentPushToken[moved]")
                // 영수증을 기다리는 사이에 다른 세션으로 옮겨 온 토큰입니다.
                jdbc.update(
                    "UPDATE push_device SET created_at = ? WHERE push_token = 'ExponentPushToken[moved]'",
                    java.sql.Timestamp.from(now),
                )
                jdbc.update(
                    "UPDATE push_device SET created_at = ? WHERE push_token <> 'ExponentPushToken[moved]'",
                    java.sql.Timestamp.from(now.minus(Duration.ofHours(1))),
                )
                insertTicket("ticket-unregistered", "ExponentPushToken[unregistered]", now.minus(Duration.ofMinutes(20)))
                insertTicket("ticket-pending", "ExponentPushToken[pending]", now.minus(Duration.ofMinutes(20)))
                insertTicket("ticket-moved", "ExponentPushToken[moved]", now.minus(Duration.ofMinutes(20)))
                insertTicket("ticket-ok", "ExponentPushToken[pending]", now.minus(Duration.ofMinutes(20)))
                insertTicket("ticket-recent", "ExponentPushToken[pending]", now.minus(Duration.ofMinutes(5)))
                insertTicket("ticket-expired", "ExponentPushToken[pending]", now.minus(Duration.ofHours(25)))
                pushSendPort.receipts =
                    mapOf(
                        "ticket-unregistered" to PushReceiptResult("DeviceNotRegistered", isDeviceNotRegistered = true),
                        "ticket-moved" to PushReceiptResult("DeviceNotRegistered", isDeviceNotRegistered = true),
                        "ticket-ok" to PushReceiptResult(null, isDeviceNotRegistered = false),
                    )

                // when
                CheckPushReceiptsUseCase(
                    pushTicketRepository,
                    pushDeviceRepository,
                    pushSendPort,
                    transactionTemplate,
                    Clock.fixed(now, ZoneOffset.UTC),
                ).check()

                // then
                assertSoftly {
                    pushSendPort.requestedTicketIds shouldBe listOf("ticket-moved", "ticket-ok", "ticket-pending", "ticket-unregistered")
                    devices(memberId) shouldBe listOf("ExponentPushToken[pending]", "ExponentPushToken[moved]")
                    tickets().map { it.first } shouldBe listOf("ticket-pending", "ticket-recent")
                }
            }
        }
    }

    private fun createNotificationsUseCase(): CreateNotificationsUseCase {
        val clock = Clock.systemUTC()
        val sender =
            NotificationPushSender(
                notificationSettingRepository,
                memberRepository,
                pushDeviceRepository,
                authSessionRepository,
                pushTicketRepository,
                pushSendPort,
                transactionTemplate,
                clock,
            )
        return CreateNotificationsUseCase(
            tripRepository,
            memberRepository,
            notificationRepository,
            participantNameResolver,
            sender,
            transactionTemplate,
            clock,
            // 발송이 끝난 뒤 결과를 확인하도록 호출한 스레드에서 바로 보냅니다.
            { it.run() },
        )
    }

    private fun createTrip(): Long {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 6, 'CONFIRMED', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    key.toString().replace("-", "").take(20),
                    key,
                ),
            )
        tripIds.add(tripId)
        return tripId
    }

    private fun createMember(): Long {
        val memberId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, created_at, updated_at) VALUES ('GOOGLE', 'ACTIVE', now(), now()) RETURNING id",
                    Long::class.java,
                ),
            )
        memberIds.add(memberId)
        return memberId
    }

    private fun participant(
        tripId: Long,
        nickname: String,
    ): Participant {
        val memberId = createMember()
        val tripMemberId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                        "VALUES (?, ?, ?, 'MEMBER', 'MEMBER', now(), now()) RETURNING id",
                    Long::class.java,
                    tripId,
                    memberId,
                    nickname,
                ),
            )
        return Participant(memberId, tripMemberId)
    }

    private fun insertSettlement(tripId: Long): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, settlement_method, status, created_at, updated_at) " +
                    "VALUES (?, 'SINGLE_CURRENCY', 'IN_PROGRESS', now(), now()) RETURNING id",
                Long::class.java,
                tripId,
            ),
        )

    /** 새 로그인 세션에 [pushToken]을 등록하고 세션 ID를 반환합니다. */
    private fun register(
        memberId: Long,
        pushToken: String,
    ): UUID {
        val sessionId =
            UUID.fromString(SignedJWT.parse(authTokenCreator.createMemberTokens(memberId).accessToken).jwtClaimsSet.getStringClaim("sid"))
        registerPushTokenUseCase.register(memberId, sessionId, pushToken)
        return sessionId
    }

    private fun insertTicket(
        id: String,
        pushToken: String,
        createdAt: Instant,
    ) {
        jdbc.update(
            "INSERT INTO push_ticket (id, push_token, created_at) VALUES (?, ?, ?)",
            id,
            pushToken,
            java.sql.Timestamp.from(createdAt),
        )
    }

    private fun devices(memberId: Long): List<String?> =
        jdbc.queryForList("SELECT push_token FROM push_device WHERE member_id = ? ORDER BY id", String::class.java, memberId)

    private fun tickets(): List<Pair<String?, String?>> =
        jdbc.query("SELECT id, push_token FROM push_ticket ORDER BY id") { rs, _ -> rs.getString("id") to rs.getString("push_token") }

    private data class Participant(
        val memberId: Long,
        val tripMemberId: Long,
    )

    /** 보낸 메시지와 영수증을 요청한 티켓 ID를 기록하고, 정해 둔 티켓 오류와 영수증을 돌려줍니다. */
    private class RecordingPushSendPort : PushSendPort {
        val sent = mutableListOf<PushMessage>()
        val requestedTicketIds = mutableListOf<String>()
        var ticketErrors: Map<String, String> = emptyMap()
        var receipts: Map<String, PushReceiptResult> = emptyMap()

        override fun send(messages: List<PushMessage>): List<PushTicketResult> {
            sent += messages
            return messages.map {
                val error = ticketErrors[it.pushToken]
                PushTicketResult(it.pushToken, if (error == null) "ticket-${it.pushToken}" else null, error, error == "DeviceNotRegistered")
            }
        }

        override fun getReceipts(ticketIds: List<String>): Map<String, PushReceiptResult> {
            requestedTicketIds += ticketIds
            return ticketIds.mapNotNull { id -> receipts[id]?.let { id to it } }.toMap()
        }

        fun reset() {
            sent.clear()
            requestedTicketIds.clear()
            ticketErrors = emptyMap()
            receipts = emptyMap()
        }
    }
}
