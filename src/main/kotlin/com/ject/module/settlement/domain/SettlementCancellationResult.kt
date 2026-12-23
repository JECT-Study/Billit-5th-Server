package com.ject.module.settlement.domain

/** 취소한 발행 정산입니다. [status]는 항상 `CANCELED`입니다. */
data class SettlementCancellationResult(
    val settlementId: Long,
    val status: SettlementStatus,
)
