package com.ject.module.notification.usecase

import com.ject.module.member.domain.MemberRepository
import com.ject.module.notification.domain.Notification
import com.ject.module.notification.domain.NotificationRepository
import com.ject.module.notification.domain.NotificationType
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripParticipantResult
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 정산 확정, 정산 취소, 수령 확인과 지출 저장이 커밋된 뒤 받는 회원의 알림함에 알림을 저장합니다.
 *
 * 받는 회원은 알림을 저장하는 시점에 그 여행에 참여 중(`MEMBER`)인 로그인 참여자입니다. 원인 처리가 커밋된 뒤 여행을 나갔거나 탈퇴한 회원은 받지 않습니다.
 * 저장하는 시점에 여행이 삭제됐으면 아무에게도 저장하지 않습니다. 삭제된 여행에서도 수령 확인은 할 수 있으므로 수령 확인 알림도 여기서 거릅니다.
 *
 * 저장 전에 받는 회원의 행을 회원 ID 순서로 공유 잠금으로 잠그고 탈퇴한 회원은 뺍니다.
 * 탈퇴도 회원 행을 먼저 잠그므로, 탈퇴가 알림을 지운 뒤 그 회원의 알림이 새로 생기지 않습니다.
 * 한 이벤트의 알림은 한 트랜잭션에서 함께 저장하며, 실패하면 하나도 저장하지 않습니다.
 */
@Service
class CreateNotificationsUseCase(
    private val tripRepository: TripRepository,
    private val memberRepository: MemberRepository,
    private val notificationRepository: NotificationRepository,
    private val clock: Clock,
) {
    /** 송금 관계의 송금인과 수령인 [transferTripMemberIds] 중 관리자를 뺀 회원에게 정산 요청 알림을 저장합니다. */
    @Transactional
    fun settlementRequested(
        tripId: Long,
        settlementId: Long,
        transferTripMemberIds: Set<Long>,
    ) {
        val recipients = activeMembers(tripId, transferTripMemberIds).filter { it.role != TripMemberRole.ADMIN }
        save(recipients, NotificationType.SETTLEMENT_REQUESTED, tripId, actorTripMemberId = null, settlementId, expenseId = null)
    }

    /** 정산 요청 알림과 같은 기준으로 정산 취소 알림을 저장합니다. 정산 요청 알림을 받았는지는 보지 않습니다. */
    @Transactional
    fun settlementCanceled(
        tripId: Long,
        settlementId: Long,
        transferTripMemberIds: Set<Long>,
    ) {
        val recipients = activeMembers(tripId, transferTripMemberIds).filter { it.role != TripMemberRole.ADMIN }
        save(recipients, NotificationType.SETTLEMENT_CANCELED, tripId, actorTripMemberId = null, settlementId, expenseId = null)
    }

    /** 송금인 [senderTripMemberId]에게 수령 확인 알림을 저장합니다. 문구의 `○○`은 수령인 [receiverTripMemberId]입니다. */
    @Transactional
    fun transferReceived(
        tripId: Long,
        settlementId: Long,
        senderTripMemberId: Long,
        receiverTripMemberId: Long,
    ) {
        val recipients = activeMembers(tripId, setOf(senderTripMemberId))
        save(recipients, NotificationType.TRANSFER_RECEIVED, tripId, receiverTripMemberId, settlementId, expenseId = null)
    }

    /** 결제자와 부담자 중 기록자를 뺀 회원에게 지출 등록 알림을 저장합니다. 문구의 `○○`은 기록자 [createdByTripMemberId]입니다. */
    @Transactional
    fun expenseCreated(
        tripId: Long,
        expenseId: Long,
        createdByTripMemberId: Long,
        payerTripMemberId: Long,
        shareTripMemberIds: Set<Long>,
    ) {
        val candidates = (shareTripMemberIds + payerTripMemberId) - createdByTripMemberId
        val recipients = activeMembers(tripId, candidates)
        save(recipients, NotificationType.EXPENSE_CREATED, tripId, createdByTripMemberId, settlementId = null, expenseId)
    }

    /** [tripMemberIds] 중 지금 여행에 참여 중인 로그인 참여자입니다. 여행이 없거나 삭제됐으면 빈 목록입니다. */
    private fun activeMembers(
        tripId: Long,
        tripMemberIds: Set<Long>,
    ): List<TripParticipantResult> {
        tripRepository.findTripStatus(tripId) ?: return emptyList()
        return tripRepository.findParticipants(tripId).filter {
            it.tripMemberId in tripMemberIds && it.status == TripMemberStatus.MEMBER && it.memberId != null
        }
    }

    private fun save(
        recipients: List<TripParticipantResult>,
        type: NotificationType,
        tripId: Long,
        actorTripMemberId: Long?,
        settlementId: Long?,
        expenseId: Long?,
    ) {
        val memberIds =
            recipients
                .map { checkNotNull(it.memberId) }
                .distinct()
                .sorted()
                .filter { memberRepository.lockIfNotWithdrawn(it) }
        if (memberIds.isEmpty()) {
            return
        }
        val createdAt = clock.instant()
        notificationRepository.saveAll(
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
            },
        )
    }
}
