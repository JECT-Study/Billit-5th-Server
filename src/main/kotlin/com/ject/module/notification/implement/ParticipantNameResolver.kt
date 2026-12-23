package com.ject.module.notification.implement

import com.ject.module.member.domain.MemberRepository
import com.ject.module.trip.domain.LeftParticipantNamePolicy
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripParticipantResult
import com.ject.module.trip.domain.WithdrawnParticipantNamePolicy
import org.springframework.stereotype.Component

/** 알림 문구의 `○○`에 넣을 참여자 이름을 정합니다. 알림함과 푸시가 같은 이름을 쓰도록 한곳에 둡니다. */
@Component
class ParticipantNameResolver(
    private val memberRepository: MemberRepository,
) {
    /**
     * 여행마다 참여자 ID별 표시 이름을 반환합니다. 여행 참여자 ID는 여행마다 다르므로 한 맵에 모읍니다.
     *
     * 여행방 닉네임을 쓰고, 탈퇴 회원은 [WithdrawnParticipantNamePolicy]에 따라 여행의 탈퇴 회원 전체를 세어 '탈퇴한 사용자 N'으로 부릅니다.
     * 나간 회원은 [LeftParticipantNamePolicy]에 따라 여행에서 나간 순서대로 세어 '나간 회원 N'으로 부릅니다.
     */
    fun displayNames(participantsByTrip: Collection<Collection<TripParticipantResult>>): Map<Long, String> {
        val withdrawnNames = withdrawnNames(participantsByTrip)
        val leftNames = leftNames(participantsByTrip)
        return participantsByTrip
            .flatten()
            .mapNotNull { participant ->
                val name = withdrawnNames[participant.tripMemberId] ?: leftNames[participant.tripMemberId] ?: participant.tripNickname
                name?.let { participant.tripMemberId to it }
            }.toMap()
    }

    private fun leftNames(participantsByTrip: Collection<Collection<TripParticipantResult>>): Map<Long, String> =
        participantsByTrip
            .flatMap { participants ->
                LeftParticipantNamePolicy
                    .names(participants.map { LeftParticipantNamePolicy.Participant(it.tripMemberId, it.status, it.leftAt) })
                    .entries
            }.associate { it.key to it.value }

    private fun withdrawnNames(participantsByTrip: Collection<Collection<TripParticipantResult>>): Map<Long, String> {
        val withdrawnByTrip = participantsByTrip.map { participants -> participants.filter { it.status == TripMemberStatus.WITHDRAWN } }
        if (withdrawnByTrip.all { it.isEmpty() }) {
            return emptyMap()
        }
        val withdrawnAts =
            memberRepository.findWithdrawnMembers(withdrawnByTrip.flatten().mapNotNull { it.memberId }).associate {
                it.memberId to it.withdrawnAt
            }
        return withdrawnByTrip
            .flatMap { withdrawn ->
                WithdrawnParticipantNamePolicy
                    .names(withdrawn.associate { it.tripMemberId to (it.memberId?.let { id -> withdrawnAts[id] } ?: it.guestWithdrawnAt) })
                    .entries
            }.associate { it.key to it.value }
    }
}
