package com.ject.module.member.domain

/** 탈퇴 전에 보여 줄 미완료 송금 관계가 있는 여행과, 관리자 탈퇴로 다른 참여자도 접근하지 못하게 되는 여행입니다. */
data class WithdrawalPreviewResult(
    val incompleteTrips: List<IncompleteTrip>,
    val affectedCreatedTripIds: List<Long>,
) {
    data class IncompleteTrip(
        val tripId: Long,
        val tripName: String,
        val incompleteTransferCount: Long,
    )
}
