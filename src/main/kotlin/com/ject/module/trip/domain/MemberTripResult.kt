package com.ject.module.trip.domain

import java.time.LocalDate

/** 회원이 참여자로 남아 있는 여행 하나와 그 여행에서의 참여자 ID입니다. */
data class MemberTripResult(
    val tripId: Long,
    val tripMemberId: Long,
    val tripName: String,
    val startDate: LocalDate,
    val endDate: LocalDate,
)
