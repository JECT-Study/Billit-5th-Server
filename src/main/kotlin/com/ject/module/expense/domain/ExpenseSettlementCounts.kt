package com.ject.module.expense.domain

data class ExpenseSettlementCounts(
    val unsettledExpenseCount: Long,
    val inProgressSettlementCount: Long,
)
