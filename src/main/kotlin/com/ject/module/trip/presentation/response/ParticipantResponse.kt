package com.ject.module.trip.presentation.response

import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus

/**
 * 명세의 `Participant`입니다. [memberId]는 비로그인 참여자와 탈퇴 회원이면 `null`이고, [shareAmountKrw]는 소수점 이하 2자리 원화 금액 문자열입니다.
 * [profileImageUrl]은 참여 중인 회원이 등록한 프로필 이미지를 1시간 동안 열 수 있는 주소이며 그 밖이면 `null`입니다.
 */
data class ParticipantResponse(
    val tripMemberId: String,
    val memberId: String?,
    val tripNickname: String,
    val role: TripMemberRole,
    val participantStatus: TripMemberStatus,
    val shareAmountKrw: String,
    val profileImageUrl: String?,
)
