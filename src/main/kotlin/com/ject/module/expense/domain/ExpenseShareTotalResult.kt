package com.ject.module.expense.domain

/** 여행 참여자 한 명의 원화 부담액 합계입니다. [krwAmount]는 삭제되지 않은 지출의 원화 부담액을 더한 1원 단위 값입니다. */
data class ExpenseShareTotalResult(
    val tripMemberId: Long,
    val krwAmount: Long,
)
