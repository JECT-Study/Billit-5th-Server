package com.ject.module.notification.usecase

import com.ject.module.member.domain.MemberRepository
import com.ject.module.notification.domain.Notification
import com.ject.module.notification.domain.NotificationListResult
import com.ject.module.notification.domain.NotificationMessage
import com.ject.module.notification.domain.NotificationRepository
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripParticipantResult
import com.ject.module.trip.domain.TripRepository
import com.ject.module.trip.domain.WithdrawnParticipantNamePolicy
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 회원 본인이 받은 알림을 최근에 받은 순서로 페이지 단위로 조회합니다. */
@Service
class ListNotificationsUseCase(
    private val notificationRepository: NotificationRepository,
    private val tripRepository: TripRepository,
    private val memberRepository: MemberRepository,
    private val clock: Clock,
) {
    /**
     * 1. 받은 지 [Notification.RETENTION]이 지나지 않은 알림을 받은 시각의 역순, 같으면 알림 ID의 역순으로 조회합니다.
     *    삭제 배치가 아직 지우지 않은 알림도 기간이 지났으면 뺍니다.
     * 2. 문구는 조회할 때의 여행 이름과 여행방 닉네임으로 만듭니다. 나간 여행과 삭제된 여행의 알림도 보여 줍니다.
     * 3. 문구의 `○○`이 탈퇴 회원이면 [WithdrawnParticipantNamePolicy]에 따라 여행의 탈퇴 회원 전체를 세어 '탈퇴한 사용자 N'으로 부릅니다.
     * 4. 여행이 삭제됐거나 요청한 회원이 그 여행에 참여 중(`MEMBER`)이 아니면 여행을 열 수 없다고 표시합니다.
     *
     * 전체 건수와 페이지 항목이 같은 시점의 데이터를 보도록 `REPEATABLE READ` 읽기 전용 트랜잭션 하나로 조회합니다.
     * 여행의 참여자는 페이지에 나온 여행마다 한 번씩 읽습니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(
        memberId: Long,
        page: Int,
        size: Int,
    ): NotificationListResult {
        val since = clock.instant().minus(Notification.RETENTION)
        val offset = page.toLong() * size
        val totalElements = notificationRepository.countReceived(memberId, since)
        // 조회 시작 위치가 전체 건수 이상이거나 Int 범위를 넘으면 꺼낼 알림이 없으므로 조회하지 않습니다.
        val notifications =
            if (offset >= totalElements || offset > Int.MAX_VALUE) {
                emptyList()
            } else {
                notificationRepository.findReceived(memberId, since, offset.toInt(), size)
            }

        val tripIds = notifications.map { it.tripId }.distinct()
        val trips = tripRepository.findTripNames(tripIds).associateBy { it.tripId }
        val participants =
            tripIds.associateWith {
                tripRepository.findParticipants(it).associateBy { participant ->
                    participant.tripMemberId
                }
            }
        val withdrawnNames = withdrawnNames(participants.values.map { it.values })

        return NotificationListResult(
            items =
                notifications.map { notification ->
                    val trip = trips.getValue(notification.tripId)
                    val tripParticipants = participants.getValue(notification.tripId)
                    val me = tripParticipants.values.firstOrNull { it.memberId == memberId }
                    val actorName =
                        notification.actorTripMemberId?.let {
                            val actor = tripParticipants.getValue(it)
                            withdrawnNames[it] ?: checkNotNull(actor.tripNickname)
                        }
                    NotificationListResult.Item(
                        notificationId = checkNotNull(notification.id),
                        type = notification.type,
                        message = NotificationMessage.of(notification.type, trip.name, actorName),
                        tripId = notification.tripId,
                        settlementId = notification.settlementId,
                        expenseId = notification.expenseId,
                        isTripAvailable = !trip.isDeleted && me?.status == TripMemberStatus.MEMBER,
                        createdAt = notification.createdAt,
                    )
                },
            totalElements = totalElements,
            hasNext = offset + size < totalElements,
        )
    }

    /** 여행마다 그 여행의 탈퇴 회원 전체를 세어 정한 표시 이름입니다. 여행 참여자 ID는 여행마다 다르므로 한 맵에 모읍니다. */
    private fun withdrawnNames(participantsByTrip: List<Collection<TripParticipantResult>>): Map<Long, String> {
        val withdrawnByTrip = participantsByTrip.map { participants -> participants.filter { it.status == TripMemberStatus.WITHDRAWN } }
        if (withdrawnByTrip.all { it.isEmpty() }) {
            return emptyMap()
        }
        val withdrawnAts =
            memberRepository.findWithdrawnMembers(withdrawnByTrip.flatten().mapNotNull { it.memberId }).associate {
                it.memberId to
                    it.withdrawnAt
            }
        return withdrawnByTrip
            .flatMap { withdrawn ->
                WithdrawnParticipantNamePolicy
                    .names(withdrawn.associate { it.tripMemberId to it.memberId?.let { id -> withdrawnAts[id] } })
                    .entries
            }.associate { it.key to it.value }
    }
}
