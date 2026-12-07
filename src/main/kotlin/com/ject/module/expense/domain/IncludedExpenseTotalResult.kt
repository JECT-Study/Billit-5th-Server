package com.ject.module.expense.domain

/**
 * 정산 하나에 포함한 지출 중 결제 통화가 [currency]인 지출의 건수와 합계입니다. 금액은 통화의 최소 단위 정수입니다.
 *
 * [amount]는 결제 통화 결제액의 합계이고 [krwAmount]는 원화 환산액의 합계입니다.
 */
data class IncludedExpenseTotalResult(
    val settlementId: Long,
    val currency: ExpenseCurrency,
    val expenseCount: Long,
    val amount: Long,
    val krwAmount: Long,
)
