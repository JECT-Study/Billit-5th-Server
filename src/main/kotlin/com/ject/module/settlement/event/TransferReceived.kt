package com.ject.module.settlement.event

/** 수령인이 송금 관계 [transferId]의 받았어요를 확정했습니다. */
data class TransferReceived(
    val tripId: Long,
    val settlementId: Long,
    val transferId: Long,
    val senderTripMemberId: Long,
    val receiverTripMemberId: Long,
)
