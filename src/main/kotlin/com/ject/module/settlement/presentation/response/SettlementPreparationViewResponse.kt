package com.ject.module.settlement.presentation.response

import com.ject.module.settlement.domain.SettlementStatus
import java.time.Instant

/** 명세의 `PreparationView`입니다. 잠금 토큰은 담지 않습니다. */
data class SettlementPreparationViewResponse(
    val settlementId: String,
    val status: SettlementStatus,
    val expenseIds: List<String>,
    val settlementMethod: String?,
    val expiresAt: Instant,
    val createdAt: Instant?,
)
