package com.ject.module.trip.domain

/** 여행 이름과 삭제 여부입니다. 삭제된 여행도 이름을 보여 주는 화면에서 씁니다. */
data class TripNameResult(
    val tripId: Long,
    val name: String,
    val isDeleted: Boolean,
)
