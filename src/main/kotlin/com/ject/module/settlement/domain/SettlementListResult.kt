package com.ject.module.settlement.domain

import com.ject.module.expense.domain.ExpenseCurrency
import java.math.BigDecimal
import java.time.Instant

/** 여행의 발행한 정산 목록의 한 페이지입니다. [totalElements]는 필터 조건에 맞는 전체 정산 수입니다. */
data class SettlementListResult(
    val items: List<Item>,
    val totalElements: Long,
    val hasNext: Boolean,
) {
    /**
     * [expenseCount]는 정산에 포함한 지출 건수이고 [createdAt]은 정산을 확정해 발행한 시각입니다.
     *
     * - [totals]는 정산 통화별 총액이며 통화 순입니다. 원화 통합이면 KRW 하나입니다.
     * - [mySendTotals]는 확정할 때 요청자가 보내야 했던 금액의 통화별 합계이며 통화 순입니다. 수령 확인한 송금도 더하고 탈퇴 회원의 송금 관계를 지워도 바뀌지 않으며, 보낼 송금이 없으면 비어 있습니다.
     */
    data class Item(
        val settlementId: Long,
        val tripId: Long,
        val status: SettlementStatus,
        val settlementMethod: SettlementMethod,
        val expenseCount: Int,
        val createdAt: Instant,
        val totals: List<CurrencyAmount>,
        val mySendTotals: List<CurrencyAmount>,
    )

    data class CurrencyAmount(
        val currency: ExpenseCurrency,
        val amount: BigDecimal,
    )
}
