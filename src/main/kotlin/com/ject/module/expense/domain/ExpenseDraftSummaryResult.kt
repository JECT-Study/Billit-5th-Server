package com.ject.module.expense.domain

import java.math.BigDecimal
import java.time.Instant

/** 지출 임시저장본 목록의 항목입니다. 입력하지 않은 [amount]와 [currency]는 `null`입니다. */
data class ExpenseDraftSummaryResult(
    val expenseDraftId: Long,
    val tripId: Long,
    val tripName: String,
    val name: String,
    val amount: BigDecimal?,
    val currency: ExpenseCurrency?,
    val savedAt: Instant,
)
