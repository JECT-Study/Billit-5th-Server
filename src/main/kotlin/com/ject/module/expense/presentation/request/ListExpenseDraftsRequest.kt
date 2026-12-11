package com.ject.module.expense.presentation.request

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min

/** 여행의 지출 임시저장본 목록과 내 지출 임시저장본 목록이 함께 쓰는 페이지 요청입니다. */
data class ListExpenseDraftsRequest(
    @field:Min(0)
    val page: Int = 0,
    @field:Min(1)
    @field:Max(100)
    val size: Int = 20,
)
