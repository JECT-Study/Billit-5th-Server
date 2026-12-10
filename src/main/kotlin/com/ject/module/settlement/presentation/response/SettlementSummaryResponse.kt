package com.ject.module.settlement.presentation.response

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.presentation.SettlementMethodType
import java.time.Instant

/**
 * 명세의 `SettlementSummary`입니다. ID는 문자열, 금액은 소수점 2자리 문자열입니다.
 *
 * [mySendTotals]는 요청자가 보낼 송금이 없으면 빈 배열, 일부 기록을 삭제한 정산이면 `null`입니다.
 */
data class SettlementSummaryResponse(
    val settlementId: String,
    val tripId: String,
    val status: SettlementStatus,
    val settlementMethod: SettlementMethodType,
    val expenseCount: Int,
    val createdAt: Instant,
    val totals: List<CurrencyTotal>,
    val mySendTotals: List<CurrencyTotal>?,
) {
    /** 명세의 `CurrencyTotal`입니다. */
    data class CurrencyTotal(
        val currency: ExpenseCurrency,
        val amount: String,
    )
}
