package com.ject.module.trip.domain

import java.time.Instant
import java.time.LocalDate

/**
 * 회원이 참여자로 남아 있는 여행 하나와 그 여행에서의 참여자 ID입니다.
 *
 * [leftAt]은 회원이 그 여행을 나간 시각이며 참여 중이거나 다시 참여했으면 `null`입니다. [tripDeletedAt]은 여행이 삭제된 시각이며 삭제되지 않았으면 `null`입니다.
 */
data class MemberTripResult(
    val tripId: Long,
    val tripMemberId: Long,
    val tripName: String,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val leftAt: Instant?,
    val tripDeletedAt: Instant?,
)
