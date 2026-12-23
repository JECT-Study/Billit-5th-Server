package com.ject.module.settlement.presentation.response

import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.presentation.SettlementMethodType
import java.time.Instant
import java.time.LocalDate

/** 명세의 `StatementSummary`입니다. ID는 문자열, 금액은 소수점 2자리 문자열입니다. */
data class StatementSummaryResponse(
    val settlementId: String,
    val tripId: String,
    val tripName: String,
    val tripStartDate: LocalDate,
    val tripEndDate: LocalDate,
    val status: SettlementStatus,
    val settlementMethod: SettlementMethodType,
    val expenseCount: Int,
    val createdAt: Instant,
    val totals: List<SettlementSummaryResponse.CurrencyTotal>,
    val tripMemberId: String,
    val mySendTotals: List<SettlementSummaryResponse.CurrencyTotal>?,
)
