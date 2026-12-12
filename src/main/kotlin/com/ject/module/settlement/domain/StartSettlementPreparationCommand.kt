package com.ject.module.settlement.domain

/** 정산 준비에 넣을 지출입니다. [expenseIds]는 요청의 순서를 유지하며, 같은 ID가 여러 번 들어와도 됩니다. */
data class StartSettlementPreparationCommand(
    val expenseIds: List<Long>,
)
