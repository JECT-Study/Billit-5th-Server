package com.ject.module.expense.domain

/** 정산 준비가 지출을 점유하지 못한 이유입니다. */
enum class ExpenseUnavailableReason {
    NOT_FOUND,
    IN_OTHER_SETTLEMENT,
    EDIT_LOCKED,
}
