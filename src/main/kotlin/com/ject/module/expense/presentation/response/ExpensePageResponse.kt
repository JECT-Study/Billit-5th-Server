package com.ject.module.expense.presentation.response

import com.ject.global.pagination.PageInfo

/** 명세의 지출 목록 응답입니다. 공통 페이지 응답에 [hasDeletedRecords]를 더합니다. */
data class ExpensePageResponse(
    val data: List<ExpenseSummaryResponse>,
    val page: PageInfo,
    val hasDeletedRecords: Boolean,
)
