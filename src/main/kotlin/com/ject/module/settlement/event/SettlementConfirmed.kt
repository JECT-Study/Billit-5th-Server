package com.ject.module.settlement.event

/**
 * 관리자가 송금 관계가 있는 정산을 확정했습니다. 송금 관계가 없어 바로 완료한 정산은 발행하지 않습니다.
 *
 * [transferTripMemberIds]는 송금 관계의 송금인과 수령인의 여행 참여자 ID이며 관리자도 포함합니다.
 */
data class SettlementConfirmed(
    val tripId: Long,
    val settlementId: Long,
    val transferTripMemberIds: Set<Long>,
)
