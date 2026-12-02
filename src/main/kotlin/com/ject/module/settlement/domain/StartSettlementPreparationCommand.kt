package com.ject.module.settlement.domain

import java.time.LocalDate

/** 정산 준비에 넣을 지출을 고른 방식과 대상입니다. */
sealed interface StartSettlementPreparationCommand {
    /** 지출 ID를 하나씩 고릅니다. 같은 ID가 여러 번 들어와도 됩니다. */
    data class Explicit(
        val expenseIds: List<Long>,
    ) : StartSettlementPreparationCommand

    /** 지출 목록과 같은 결제 날짜 필터([fromDate]부터 [toDate]까지, 양 끝 포함)에 맞는 지출 전체에서 [excludedExpenseIds]를 뺍니다. */
    data class Filter(
        val fromDate: LocalDate?,
        val toDate: LocalDate?,
        val excludedExpenseIds: List<Long>,
    ) : StartSettlementPreparationCommand
}
