package com.ject.module.settlement.presentation.response

import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.presentation.SettlementMethodType
import java.time.Instant

/** 명세의 `Preparation`입니다. 준비를 시작할 때는 정산 방식을 고르기 전이고 발행 전이므로 [settlementMethod]와 [createdAt]은 `null`입니다. */
data class SettlementPreparationResponse(
    val settlementId: String,
    val status: SettlementStatus,
    val expenseIds: List<String>,
    val settlementMethod: SettlementMethodType?,
    val lockToken: String,
    val expiresAt: Instant,
    val createdAt: Instant?,
)
