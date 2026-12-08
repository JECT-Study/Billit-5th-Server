package com.ject.module.trip.presentation.response

data class TripLeavePreviewResponse(
    val unsettledExpenseCount: Long,
    val inProgressSettlementCount: Long,
)
