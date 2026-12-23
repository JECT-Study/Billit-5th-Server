package com.ject.module.trip.domain

import java.time.Instant

/**
 * 탈퇴 회원의 표시 이름을 정합니다. 여행 상세와 정산서가 같은 탈퇴 회원을 같은 이름으로 부르게 합니다.
 *
 * 탈퇴 회원은 회원 ID를 숨기고, 여행의 탈퇴 회원을 탈퇴한 순서대로 세어 '탈퇴한 사용자 N'으로 부릅니다.
 */
object WithdrawnParticipantNamePolicy {
    private const val NAME_PREFIX = "탈퇴한 사용자 "

    /**
     * [withdrawnAts]의 키는 여행의 탈퇴 회원 전체의 여행 참여자 ID이고 값은 탈퇴 시각입니다. 비로그인 참여자는 [TripMember.guestWithdrawnAt]을 넘깁니다. 여행의 일부 탈퇴 회원만 넘기면 번호가 달라집니다.
     *
     * 탈퇴 시각이 빠른 순으로 1부터 번호를 붙입니다. 탈퇴 시각을 모르는 회원은 맨 뒤에 두고, 시각이 같거나 모르면 여행 참여자 ID 순입니다.
     */
    fun names(withdrawnAts: Map<Long, Instant?>): Map<Long, String> =
        withdrawnAts.entries
            .sortedWith(compareBy<Map.Entry<Long, Instant?>, Instant?>(nullsLast()) { it.value }.thenBy { it.key })
            .mapIndexed { index, entry -> entry.key to "$NAME_PREFIX${index + 1}" }
            .toMap()
}
