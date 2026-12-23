package com.ject.module.expense.domain

import java.time.LocalDate

/**
 * 지출 한 건의 이름, 결제 날짜, 결제자, 결제액과 참여자별 부담액입니다. 다른 업무가 저장된 금액으로 계산하고 지출별로 보여 줄 때 씁니다. 금액은 통화의 최소 단위 정수입니다.
 *
 * [amount]는 결제 통화의 최종 결제액이고 [krwAmount]는 그 원화 환산액입니다. [shares]는 여행 참여자 ID 오름차순이며, 부담액 행이 없으면 비어 있습니다.
 */
data class ExpenseAmountResult(
    val expenseId: Long,
    val name: String,
    val paidDate: LocalDate,
    val currency: ExpenseCurrency,
    val amount: Long,
    val krwAmount: Long,
    val payerTripMemberId: Long,
    val shares: List<Share>,
) {
    /** [amount]는 결제 통화의 부담액이고 [krwAmount]는 원화 부담액입니다. */
    data class Share(
        val tripMemberId: Long,
        val amount: Long,
        val krwAmount: Long,
    )
}
