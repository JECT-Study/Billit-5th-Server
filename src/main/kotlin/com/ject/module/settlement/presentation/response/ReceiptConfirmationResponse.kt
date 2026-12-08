package com.ject.module.settlement.presentation.response

import com.ject.module.settlement.domain.SettlementStatus
import java.time.Instant

/** 명세의 `ReceiptConfirmation`입니다. */
data class ReceiptConfirmationResponse(
    val transferId: String,
    val receivedAt: Instant,
    val settlementId: String,
    val status: SettlementStatus,
)
