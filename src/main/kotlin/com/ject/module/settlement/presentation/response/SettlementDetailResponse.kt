package com.ject.module.settlement.presentation.response

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.presentation.SettlementMethodType
import java.time.Instant

/**
 * 명세의 `SettlementDetail`입니다. ID는 문자열, 금액은 소수점 2자리 문자열입니다.
 *
 * [createdAt]은 정산을 확정해 발행한 시각입니다. [transfers]는 송금 관계가 없으면 빈 배열입니다.
 */
data class SettlementDetailResponse(
    val settlementId: String,
    val tripId: String,
    val status: SettlementStatus,
    val settlementMethod: SettlementMethodType,
    val expenseCount: Int,
    val createdAt: Instant,
    val totals: List<Total>,
    val hasDeletedRecords: Boolean,
    val tripMemberIds: List<String>,
    val transfers: List<Transfer>,
) {
    /** 명세의 `CurrencyTotal`입니다. */
    data class Total(
        val currency: ExpenseCurrency,
        val amount: String,
    )

    /** 명세의 `Transfer`입니다. [receivedAt]은 수령을 확인하지 않았으면 `null`로 응답합니다. */
    data class Transfer(
        val transferId: String,
        val senderTripMemberId: String,
        val receiverTripMemberId: String,
        val currency: ExpenseCurrency,
        val amount: String,
        val receivedAt: Instant?,
        val isReceivable: Boolean,
    )
}
