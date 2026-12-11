package com.ject.module.expense.domain

/** 지출 임시저장본 목록 한 페이지와 조건에 맞는 전체 건수입니다. */
data class ExpenseDraftListResult(
    val items: List<ExpenseDraftSummaryResult>,
    val totalElements: Long,
    val hasNext: Boolean,
)
