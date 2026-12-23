package com.ject.module.notification.usecase

import com.ject.module.member.domain.MemberRepository
import com.ject.module.notification.domain.Notification
import com.ject.module.notification.domain.NotificationMessage
import com.ject.module.notification.domain.NotificationRepository
import com.ject.module.notification.domain.NotificationType
import com.ject.module.notification.implement.NotificationPushSender
import com.ject.module.notification.implement.ParticipantNameResolver
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripParticipantResult
import com.ject.module.trip.domain.TripRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.util.concurrent.Executor

/**
 * 정산 확정, 정산 취소, 수령 확인과 지출 저장이 커밋된 뒤 받는 회원의 알림함에 알림을 저장하고 푸시를 보냅니다.
 * 회원이 마케팅 알림을 켠 뒤에는 여행과 관계없이 그 회원에게만 수신 동의 알림을 저장하고 푸시를 보냅니다([marketingAgreed]).
 *
 * 받는 회원은 알림을 저장하는 시점에 그 여행에 참여 중(`MEMBER`)인 로그인 참여자입니다. 원인 처리가 커밋된 뒤 여행을 나갔거나 탈퇴한 회원은 받지 않습니다.
 * 저장하는 시점에 여행이 삭제됐으면 아무에게도 저장하지 않습니다. 삭제된 여행에서도 수령 확인은 할 수 있으므로 수령 확인 알림도 여기서 거릅니다.
 *
 * 1. 한 트랜잭션에서 받는 회원의 행을 회원 ID 순서로 공유 잠금으로 잠그고, 탈퇴한 회원을 뺀 뒤 알림을 함께 저장합니다.
 *    탈퇴도 회원 행을 먼저 잠그므로, 탈퇴가 알림을 지운 뒤 그 회원의 알림이 새로 생기지 않습니다. 실패하면 하나도 저장하지 않고 푸시도 보내지 않습니다.
 * 2. 커밋한 뒤 [pushExecutor]에 [NotificationPushSender]의 발송을 넘깁니다. 문구는 저장할 때 읽은 여행 이름과 참여자 이름으로 만듭니다.
 *    발송이 실패해도 알림함의 알림은 남고, 실패는 `push_send_failed`로 한 번 기록합니다.
 */
@Service
class CreateNotificationsUseCase(
    private val tripRepository: TripRepository,
    private val memberRepository: MemberRepository,
    private val notificationRepository: NotificationRepository,
    private val participantNameResolver: ParticipantNameResolver,
    private val notificationPushSender: NotificationPushSender,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
    @param:Qualifier("pushExecutor") private val pushExecutor: Executor,
) {
    /** 송금 관계의 송금인과 수령인 [transferTripMemberIds] 중 관리자를 뺀 회원에게 정산 요청 알림을 저장합니다. */
    fun settlementRequested(
        tripId: Long,
        settlementId: Long,
        transferTripMemberIds: Set<Long>,
    ) {
        create(NotificationType.SETTLEMENT_REQUESTED, tripId, actorTripMemberId = null, settlementId, expenseId = null) { participant ->
            participant.tripMemberId in transferTripMemberIds && participant.role != TripMemberRole.ADMIN
        }
    }

    /** 정산 요청 알림과 같은 기준으로 정산 취소 알림을 저장합니다. 정산 요청 알림을 받았는지는 보지 않습니다. */
    fun settlementCanceled(
        tripId: Long,
        settlementId: Long,
        transferTripMemberIds: Set<Long>,
    ) {
        create(NotificationType.SETTLEMENT_CANCELED, tripId, actorTripMemberId = null, settlementId, expenseId = null) { participant ->
            participant.tripMemberId in transferTripMemberIds && participant.role != TripMemberRole.ADMIN
        }
    }

    /** 송금인 [senderTripMemberId]에게 수령 확인 알림을 저장합니다. 문구의 `○○`은 수령인 [receiverTripMemberId]입니다. */
    fun transferReceived(
        tripId: Long,
        settlementId: Long,
        senderTripMemberId: Long,
        receiverTripMemberId: Long,
    ) {
        create(NotificationType.TRANSFER_RECEIVED, tripId, receiverTripMemberId, settlementId, expenseId = null) {
            it.tripMemberId == senderTripMemberId
        }
    }

    /** 결제자와 부담자 중 기록자를 뺀 회원에게 지출 등록 알림을 저장합니다. 문구의 `○○`은 기록자 [createdByTripMemberId]입니다. */
    fun expenseCreated(
        tripId: Long,
        expenseId: Long,
        createdByTripMemberId: Long,
        payerTripMemberId: Long,
        shareTripMemberIds: Set<Long>,
    ) {
        val candidates = (shareTripMemberIds + payerTripMemberId) - createdByTripMemberId
        create(NotificationType.EXPENSE_CREATED, tripId, createdByTripMemberId, settlementId = null, expenseId) {
            it.tripMemberId in candidates
        }
    }

    /**
     * 마케팅 알림을 켠 회원 [memberId] 본인에게 수신 동의 알림을 저장합니다. 여행이 없으므로 여행 참여 여부를 보지 않습니다.
     *
     * 회원이 그 사이 탈퇴했으면 저장하지 않습니다. 그 사이 마케팅 알림을 껐더라도 알림함에는 저장하고, 푸시는 [NotificationPushSender]가 보내지 않습니다.
     */
    fun marketingAgreed(memberId: Long) {
        val created =
            transactionTemplate.execute {
                if (!memberRepository.lockIfNotWithdrawn(memberId)) {
                    return@execute null
                }
                val notifications =
                    listOf(
                        Notification(
                            memberId = memberId,
                            type = NotificationType.MARKETING_AGREED,
                            tripId = null,
                            actorTripMemberId = null,
                            settlementId = null,
                            expenseId = null,
                            createdAt = clock.instant(),
                        ),
                    )
                notificationRepository.saveAll(notifications)
                CreatedNotifications(
                    notifications,
                    NotificationMessage.of(NotificationType.MARKETING_AGREED, tripName = null, actorName = null),
                )
            } ?: return
        push(NotificationType.MARKETING_AGREED, created)
    }

    private fun create(
        type: NotificationType,
        tripId: Long,
        actorTripMemberId: Long?,
        settlementId: Long?,
        expenseId: Long?,
        isCandidate: (TripParticipantResult) -> Boolean,
    ) {
        val created =
            transactionTemplate.execute {
                save(type, tripId, actorTripMemberId, settlementId, expenseId, isCandidate)
            } ?: return
        push(type, created)
    }

    private fun push(
        type: NotificationType,
        created: CreatedNotifications,
    ) {
        pushExecutor.execute {
            runCatching { notificationPushSender.send(created.notifications, created.message) }.onFailure {
                log.error(it) { "event=push_send_failed type=$type notificationIds=${created.notifications.map { n -> n.id }}" }
            }
        }
    }

    /** 알림을 저장하고 푸시 문구와 함께 반환합니다. 여행이 없거나 삭제됐거나 받는 회원이 없으면 `null`입니다. */
    private fun save(
        type: NotificationType,
        tripId: Long,
        actorTripMemberId: Long?,
        settlementId: Long?,
        expenseId: Long?,
        isCandidate: (TripParticipantResult) -> Boolean,
    ): CreatedNotifications? {
        val trip = tripRepository.findTripNames(listOf(tripId)).singleOrNull()?.takeUnless { it.isDeleted } ?: return null
        val participants = tripRepository.findParticipants(tripId)
        val memberIds =
            participants
                .filter { it.status == TripMemberStatus.MEMBER && isCandidate(it) }
                .mapNotNull { it.memberId }
                .distinct()
                .sorted()
                .filter { memberRepository.lockIfNotWithdrawn(it) }
        if (memberIds.isEmpty()) {
            return null
        }
        val actorName = actorTripMemberId?.let { participantNameResolver.displayNames(listOf(participants)).getValue(it) }
        val createdAt = clock.instant()
        val notifications =
            memberIds.map {
                Notification(
                    memberId = it,
                    type = type,
                    tripId = tripId,
                    actorTripMemberId = actorTripMemberId,
                    settlementId = settlementId,
                    expenseId = expenseId,
                    createdAt = createdAt,
                )
            }
        // 새 Entity를 저장하므로 넘긴 객체에 알림 ID가 채워집니다.
        notificationRepository.saveAll(notifications)
        return CreatedNotifications(notifications, NotificationMessage.of(type, trip.name, actorName))
    }

    private data class CreatedNotifications(
        val notifications: List<Notification>,
        val message: String,
    )

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
