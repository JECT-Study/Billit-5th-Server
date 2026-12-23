package com.ject.module.trip.domain

import java.time.Instant

/**
 * 다른 업무가 여행 참여 여부와 관리자 여부를 판단할 때 쓰는 여행 참여자 값입니다. [memberId]는 비로그인 참여자이면 `null`입니다.
 *
 * [tripNickname]은 저장된 여행방 닉네임이며 탈퇴 회원이면 `null`일 수 있습니다. 나간 회원은 나가기 전에 쓰던 닉네임이 남아 있습니다.
 * 표시 이름은 탈퇴 회원이면 [WithdrawnParticipantNamePolicy], 나간 회원이면 [LeftParticipantNamePolicy]를 따릅니다.
 */
data class TripParticipantResult(
    val tripMemberId: Long,
    val memberId: Long?,
    val tripNickname: String?,
    val role: TripMemberRole,
    val status: TripMemberStatus,
    /** 탈퇴한 비로그인 참여자의 탈퇴 시각입니다. 회원이거나 탈퇴하지 않았으면 `null`입니다. */
    val guestWithdrawnAt: Instant? = null,
    /** 여행을 나간 시각입니다. 나간 적이 없거나 다시 참여했으면 `null`이고, 나간 뒤 탈퇴한 회원은 값이 남습니다. */
    val leftAt: Instant? = null,
)
