package com.ject.module.settlement.presentation.response

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.presentation.SettlementMethodType
import com.ject.module.trip.domain.TripMemberStatus
import java.time.Instant
import java.time.LocalDate

/** 명세의 `Statement`입니다. ID는 문자열, 금액과 환율은 소수점 2자리 문자열입니다. */
data class SettlementStatementResponse(
    val settlementId: String,
    val tripId: String,
    val tripName: String,
    val status: SettlementStatus,
    val settlementMethod: SettlementMethodType,
    val expenseCount: Int,
    val createdAt: Instant,
    val totals: List<Total>,
    val hasDeletedRecords: Boolean,
    val tripMemberId: String,
    val participants: List<Participant>,
    val balances: List<Balance>,
    val transfers: List<SettlementDetailResponse.Transfer>,
    val expenses: List<Expense>,
) {
    /** 명세의 `StatementTotal`입니다. */
    data class Total(
        val currency: ExpenseCurrency,
        val amount: String,
        val expenseCount: Int,
    )

    /** 명세의 `SettlementParticipant`입니다. */
    data class Participant(
        val tripMemberId: String,
        val tripNickname: String,
        val participantStatus: TripMemberStatus,
    )

    /** 명세의 `Balance`입니다. */
    data class Balance(
        val tripMemberId: String,
        val currency: ExpenseCurrency,
        val paidAmount: String,
        val shareAmount: String,
        val balance: String,
    )

    /** 명세의 `StatementExpense`입니다. */
    data class Expense(
        val expenseId: String,
        val name: String,
        val paidDate: LocalDate,
        val paymentMethod: PaymentMethod,
        val currency: ExpenseCurrency,
        val exchangeRate: String,
        val amount: String,
        val shareAmount: String,
        val amountKrw: String,
        val shareAmountKrw: String,
        val payerTripMemberId: String,
    )
}
