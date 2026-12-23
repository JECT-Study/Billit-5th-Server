package com.ject.module.settlement.domain

import com.ject.module.expense.domain.ExpenseCurrency

/**
 * 정산 계산에 넣는 대상 지출 한 건입니다. 지출과 부담액에 저장된 값 그대로이며, 금액은 통화의 최소 단위 정수입니다.
 *
 * [amount]는 결제 통화의 최종 결제액이고 [krwAmount]는 그 원화 환산액입니다. 부담액을 포함해 금액은 모두 0 이상입니다.
 * [shares]에는 부담자가 1명 이상 겹치지 않게 있고, 부담액 합계는 [amount]와, 원화 부담액 합계는 [krwAmount]와 같아야 합니다.
 */
data class SettlementTargetExpense(
    val expenseId: Long,
    val currency: ExpenseCurrency,
    val amount: Long,
    val krwAmount: Long,
    val payerTripMemberId: Long,
    val shares: List<Share>,
) {
    data class Share(
        val tripMemberId: Long,
        val amount: Long,
        val krwAmount: Long,
    )
}
