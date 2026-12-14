package com.ject.module.expense.event

/** 새 지출을 저장했습니다. [shareTripMemberIds]는 부담액을 저장한 부담자의 여행 참여자 ID입니다. */
data class ExpenseCreated(
    val tripId: Long,
    val expenseId: Long,
    val createdByTripMemberId: Long,
    val payerTripMemberId: Long,
    val shareTripMemberIds: Set<Long>,
)
