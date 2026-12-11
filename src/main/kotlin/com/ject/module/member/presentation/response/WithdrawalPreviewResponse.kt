package com.ject.module.member.presentation.response

data class WithdrawalPreviewResponse(
    val incompleteTrips: List<IncompleteTrip>,
    val affectedCreatedTripIds: List<String>,
) {
    data class IncompleteTrip(
        val tripId: String,
        val tripName: String,
        val incompleteTransferCount: Long,
    )
}
