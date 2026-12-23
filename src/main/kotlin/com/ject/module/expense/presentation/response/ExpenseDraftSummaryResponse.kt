package com.ject.module.expense.presentation.response

import com.ject.module.expense.domain.ExpenseCurrency
import java.time.Instant

/** 명세의 `ExpenseDraftSummary`입니다. 입력하지 않은 [amount]와 [currency]는 `null`입니다. */
data class ExpenseDraftSummaryResponse(
    val expenseDraftId: String,
    val tripId: String,
    val tripName: String,
    val name: String,
    val amount: String?,
    val currency: ExpenseCurrency?,
    val savedAt: Instant,
)
