package com.ject.module.settlement.domain

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.PaymentMethod
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 정산에 포함한 지출 한 건과 참여자별 부담액의 스냅샷입니다. 값은 정산을 확정할 때의 것이며 금액은 통화의 최소 단위 정수입니다.
 *
 * [amount]는 결제 통화의 최종 결제액, [krwAmount]는 그 원화 환산액이고 [exchangeRate]는 적용 환율입니다.
 * [shares]는 여행 참여자 ID 오름차순이며, 부담액 행이 없으면 비어 있습니다.
 */
data class IncludedExpenseResult(
    val expenseId: Long,
    val name: String,
    val paidDate: LocalDate,
    val paymentMethod: PaymentMethod,
    val currency: ExpenseCurrency,
    val exchangeRate: BigDecimal,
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
