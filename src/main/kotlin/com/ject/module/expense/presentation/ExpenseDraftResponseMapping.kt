package com.ject.module.expense.presentation

import com.ject.module.expense.domain.ExpenseDraftSummaryResult
import com.ject.module.expense.presentation.response.ExpenseDraftSummaryResponse
import java.math.BigDecimal
import java.math.RoundingMode

/** 여행의 지출 임시저장본 목록과 내 지출 임시저장본 목록의 항목은 같은 `ExpenseDraftSummary`입니다. */
internal fun ExpenseDraftSummaryResult.toResponse(): ExpenseDraftSummaryResponse =
    ExpenseDraftSummaryResponse(
        expenseDraftId = expenseDraftId.toString(),
        tripId = tripId.toString(),
        tripName = tripName,
        name = name,
        amount = amount?.let(::draftAmount),
        currency = currency,
        savedAt = savedAt,
    )

/** 지출 임시저장본의 금액과 환율을 소수점 이하 2자리 문자열로 바꿉니다. 소수점 이하 2자리까지만 받아 저장하므로 반올림하지 않습니다. */
internal fun draftAmount(value: BigDecimal): String = value.setScale(2, RoundingMode.UNNECESSARY).toPlainString()
