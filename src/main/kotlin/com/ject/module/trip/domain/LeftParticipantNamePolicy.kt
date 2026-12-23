package com.ject.module.trip.domain

import java.time.Instant

/**
 * 나간 회원의 표시 이름을 정합니다. 여행 상세, 정산서와 알림이 같은 나간 회원을 같은 이름으로 부르게 합니다.
 *
 * 나간 회원은 나가기 전에 쓰던 여행방 닉네임 대신, 여행에서 나간 순서대로 세어 '나간 회원 N'으로 부릅니다.
 * 탈퇴 회원의 번호([WithdrawnParticipantNamePolicy])와 따로 세며, 누가 조회해도 같은 이름입니다.
 */
object LeftParticipantNamePolicy {
    private const val NAME_PREFIX = "나간 회원 "

    /** 번호를 정할 때 보는 여행 참여자의 값입니다. [leftAt]은 [TripMember.leftAt]입니다. */
    data class Participant(
        val tripMemberId: Long,
        val status: TripMemberStatus,
        val leftAt: Instant?,
    )

    /**
     * [participants]는 여행의 참여자 전체입니다. 일부만 넘기면 번호가 달라집니다. 반환하는 맵의 키는 나간 회원(`LEFT`)의 여행 참여자 ID입니다.
     *
     * 나간 시각이 빠른 순으로 1부터 번호를 붙입니다. 나간 시각을 모르는 회원은 맨 뒤에 두고, 시각이 같거나 모르면 여행 참여자 ID 순입니다.
     * 나간 뒤 탈퇴한 회원(`WITHDRAWN`이고 나간 시각이 남은 참여자)도 순서에 세어, 앞서 나간 회원이 탈퇴해도 뒤에 나간 회원의 번호가 바뀌지 않게 합니다.
     * 그 회원의 이름은 여기서 정하지 않고 [WithdrawnParticipantNamePolicy]를 따릅니다.
     *
     * 나간 회원이 다시 참여하면 나간 시각이 지워져 순서에서 빠지므로 뒤에 나간 회원의 번호가 당겨집니다.
     * 다시 참여는 여행 확정 전에만 할 수 있어 확정 뒤에는 번호가 당겨지지 않습니다.
     */
    fun names(participants: Collection<Participant>): Map<Long, String> =
        participants
            .filter { it.status == TripMemberStatus.LEFT || (it.status == TripMemberStatus.WITHDRAWN && it.leftAt != null) }
            .sortedWith(compareBy<Participant, Instant?>(nullsLast()) { it.leftAt }.thenBy { it.tripMemberId })
            .mapIndexedNotNull { index, participant ->
                if (participant.status == TripMemberStatus.LEFT) participant.tripMemberId to "$NAME_PREFIX${index + 1}" else null
            }.toMap()
}
