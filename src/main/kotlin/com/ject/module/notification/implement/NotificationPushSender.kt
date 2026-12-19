package com.ject.module.notification.implement

import com.ject.module.auth.domain.AuthSessionRepository
import com.ject.module.member.domain.MemberRepository
import com.ject.module.notification.domain.Notification
import com.ject.module.notification.domain.NotificationSettingRepository
import com.ject.module.notification.domain.NotificationSettings
import com.ject.module.notification.domain.NotificationType
import com.ject.module.notification.domain.PushDeviceRepository
import com.ject.module.notification.domain.PushTicket
import com.ject.module.notification.domain.PushTicketRepository
import com.ject.module.notification.usecase.port.PushMessage
import com.ject.module.notification.usecase.port.PushSendPort
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * 알림함에 저장한 알림을 받은 회원의 기기로 푸시를 보냅니다. 트랜잭션 밖에서 호출합니다.
 *
 * 1. 알림 종류의 푸시 설정을 켠 회원의 토큰 중(마케팅 수신 동의 알림은 회원이 마케팅 알림을 켜 둔 때만), 세션이 종료되지 않았고 Refresh Token이 만료되지 않은 토큰으로만 보냅니다.
 * 2. 푸시 서비스 요청은 트랜잭션 밖에서 보냅니다. 끝내 실패한 푸시는 알림함에만 남습니다.
 * 3. 접수된 티켓은 영수증을 확인하도록 저장하고, `DeviceNotRegistered`로 거절된 토큰은 영수증을 기다리지 않고 지웁니다.
 *
 * 토큰과 세션은 잠그지 않고 읽습니다. 읽은 뒤 회원이 로그아웃하거나 탈퇴하면 그 기기에 푸시가 한 번 더 갈 수 있으며, 이 경쟁은 받아들입니다.
 */
@Component
class NotificationPushSender(
    private val notificationSettingRepository: NotificationSettingRepository,
    private val memberRepository: MemberRepository,
    private val pushDeviceRepository: PushDeviceRepository,
    private val authSessionRepository: AuthSessionRepository,
    private val pushTicketRepository: PushTicketRepository,
    private val pushSendPort: PushSendPort,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    /** 한 이벤트로 저장한 [notifications]를 회원마다 [message]로 보냅니다. */
    fun send(
        notifications: List<Notification>,
        message: String,
    ) {
        val notificationByMember = notifications.associateBy { it.memberId }
        val settings = notificationSettingRepository.findAll(notificationByMember.keys)
        val pushEnabledMemberIds =
            notificationByMember.values
                .filter {
                    isPushEnabled(
                        it,
                        settings.getValue(it.memberId),
                    )
                }.map { it.memberId }
        val devices = pushDeviceRepository.findByMemberIds(pushEnabledMemberIds)
        val sentAt = clock.instant()
        val activeSessionIds = authSessionRepository.findActiveIds(devices.map { it.authSessionId }, sentAt)
        val messages =
            devices
                .filter { it.authSessionId in activeSessionIds }
                .map { PushMessage(it.pushToken, message, data(notificationByMember.getValue(it.memberId))) }
        // 알림이 오지 않았을 때 어느 단계에서 대상이 빠졌는지 구분하도록 단계별 수를 남깁니다. 토큰과 문구는 남기지 않습니다.
        val summary =
            "type=${notifications.firstOrNull()?.type} notificationIds=${notifications.map { it.id }} recipients=${notifications.size} " +
                "pushEnabled=${pushEnabledMemberIds.size} devices=${devices.size} activeDevices=${messages.size}"
        if (messages.isEmpty()) {
            log.info { "event=push_skipped $summary" }
            return
        }

        val tickets = pushSendPort.send(messages)
        log.info { "event=push_sent $summary accepted=${tickets.count { it.ticketId != null }}" }
        transactionTemplate.executeWithoutResult {
            pushTicketRepository.saveAll(tickets.mapNotNull { ticket -> ticket.ticketId?.let { PushTicket(it, ticket.pushToken, sentAt) } })
            tickets.filter { it.isDeviceNotRegistered }.forEach { pushDeviceRepository.deleteUnregistered(it.pushToken, sentAt) }
        }
        val memberByToken = devices.associate { it.pushToken to it.memberId }
        tickets
            .filter { it.error != null && !it.isDeviceNotRegistered }
            .groupBy { it.error to it.message }
            .forEach { (failure, failed) ->
                val notificationIds = failed.map { notificationByMember.getValue(memberByToken.getValue(it.pushToken)).id }
                log.error {
                    "event=push_ticket_failed error=${failure.first} count=${failed.size} " +
                        "notificationIds=$notificationIds message=${failure.second}"
                }
            }
    }

    /** 마케팅 수신 동의 알림은 `notification_setting`이 아니라 회원의 마케팅 알림 설정을 따릅니다. */
    private fun isPushEnabled(
        notification: Notification,
        settings: NotificationSettings,
    ): Boolean =
        if (notification.type == NotificationType.MARKETING_AGREED) {
            memberRepository.isMarketingPushEnabled(notification.memberId)
        } else {
            settings.isPushEnabled(notification.type)
        }

    /** 앱이 알림을 눌렀을 때 열 화면을 고르는 값입니다. ID는 API와 같이 문자열로 보내고, 없는 값은 넣지 않습니다. */
    private fun data(notification: Notification): Map<String, String> =
        listOfNotNull(
            "notificationId" to checkNotNull(notification.id).toString(),
            "type" to notification.type.name,
            notification.tripId?.let { "tripId" to it.toString() },
            notification.settlementId?.let { "settlementId" to it.toString() },
            notification.expenseId?.let { "expenseId" to it.toString() },
        ).toMap()

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
