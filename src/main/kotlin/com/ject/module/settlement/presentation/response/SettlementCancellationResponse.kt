package com.ject.module.settlement.presentation.response

import com.ject.module.settlement.domain.SettlementStatus

/** 명세의 `SettlementCancellation`입니다. */
data class SettlementCancellationResponse(
    val settlementId: String,
    val status: SettlementStatus,
)
