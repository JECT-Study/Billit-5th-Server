package com.ject.module.settlement.domain

/** 정산 하나에서 송금인이 보낼 송금 관계의 [currency]별 합계입니다. [amount]는 통화의 최소 단위 정수입니다. */
data class SettlementSendTotalResult(
    val settlementId: Long,
    val currency: String,
    val amount: Long,
)
