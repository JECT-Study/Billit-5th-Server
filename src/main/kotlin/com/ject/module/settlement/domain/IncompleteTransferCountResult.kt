package com.ject.module.settlement.domain

/** 여행 [tripId]에서 진행 중인 정산의 수령을 확인하지 않은 송금 관계 [count]건입니다. */
data class IncompleteTransferCountResult(
    val tripId: Long,
    val count: Long,
)
