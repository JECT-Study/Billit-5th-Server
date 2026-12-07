package com.ject.module.settlement.presentation.response

import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.presentation.SettlementMethodType
import java.time.Instant

/** 명세의 `PreparationView`입니다. 잠금 토큰은 담지 않습니다. [settlementMethod]는 아직 미리보기를 하지 않았으면 `null`입니다. */
data class SettlementPreparationViewResponse(
    val settlementId: String,
    val status: SettlementStatus,
    val expenseIds: List<String>,
    val settlementMethod: SettlementMethodType?,
    val expiresAt: Instant,
    val createdAt: Instant?,
)
