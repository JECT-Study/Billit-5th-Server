package com.ject.module.settlement.event

/**
 * 관리자가 발행한 정산을 취소했습니다.
 *
 * [transferTripMemberIds]는 확정할 때 저장한 송금 관계의 송금인과 수령인의 여행 참여자 ID이며 관리자도 포함합니다.
 */
data class SettlementCanceled(
    val tripId: Long,
    val settlementId: Long,
    val transferTripMemberIds: Set<Long>,
)
