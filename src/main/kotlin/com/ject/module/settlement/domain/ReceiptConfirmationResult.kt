package com.ject.module.settlement.domain

import java.time.Instant

/** 수령을 확인한 송금 관계와 그 뒤의 정산 상태입니다. [status]는 확인할 수 있는 송금이 남았으면 `IN_PROGRESS`, 모두 확인했으면 `COMPLETED`입니다. */
data class ReceiptConfirmationResult(
    val transferId: Long,
    val receivedAt: Instant,
    val settlementId: Long,
    val status: SettlementStatus,
)
