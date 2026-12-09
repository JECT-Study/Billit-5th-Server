package com.ject.module.settlement.presentation.response

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.presentation.SettlementMethodType
import java.time.LocalDate

/**
 * 명세의 `SettlementPreview`입니다. ID는 문자열, 금액은 소수점 2자리 문자열입니다.
 *
 * [balances]는 정산 방식에 따라 한 가지 타입으로만 채웁니다. 원화 통합(`KRW_UNIFIED`)이면 [KrwUnifiedBalance], 통화별(`BY_CURRENCY`)이면 [ByCurrencyBalance]입니다.
 */
data class SettlementPreviewResponse(
    val settlementId: String,
    val settlementMethod: SettlementMethodType,
    val expenseCount: Int,
    val totals: List<Total>,
    val balances: List<Balance>,
    val transfers: List<Transfer>,
) {
    /** 명세의 `PreviewTotal`입니다. */
    data class Total(
        val currency: ExpenseCurrency,
        val amount: String,
        val expenseCount: Int,
        val amountKrw: String,
    )

    /**
     * 정산 방식에 따라 [KrwUnifiedBalance]나 [ByCurrencyBalance]로 응답합니다.
     *
     * 통화별 정산의 응답에는 `shareDetails` 필드 자체가 없어야 하므로, `null`을 담는 필드 하나 대신 필드가 다른 두 타입으로 나눕니다.
     */
    sealed interface Balance

    /** 명세의 `KrwUnifiedPreviewBalance`입니다. [balance]는 받을 돈이면 양수, 보낼 돈이면 `-`로 시작하는 음수입니다. */
    data class KrwUnifiedBalance(
        val tripMemberId: String,
        val currency: ExpenseCurrency,
        val paidAmount: String,
        val shareAmount: String,
        val balance: String,
        val shareDetails: List<ShareDetail>,
        val expenses: List<Expense>,
    ) : Balance

    /** 명세의 `ByCurrencyPreviewBalance`입니다. [balance]는 받을 돈이면 양수, 보낼 돈이면 `-`로 시작하는 음수입니다. */
    data class ByCurrencyBalance(
        val tripMemberId: String,
        val currency: ExpenseCurrency,
        val paidAmount: String,
        val shareAmount: String,
        val balance: String,
        val expenses: List<Expense>,
    ) : Balance

    /** 명세의 `ShareDetail`입니다. */
    data class ShareDetail(
        val currency: ExpenseCurrency,
        val shareAmount: String,
        val shareAmountKrw: String,
    )

    /** 명세의 `PreviewExpense`입니다. [shareAmount]와 [shareAmountKrw]는 그 잔액의 참여자가 부담한 금액이며, 부담하지 않았으면 `0.00`입니다. */
    data class Expense(
        val expenseId: String,
        val name: String,
        val paidDate: LocalDate,
        val currency: ExpenseCurrency,
        val shareAmount: String,
        val shareAmountKrw: String,
        val payerTripMemberId: String,
    )

    /** 명세의 `TransferPreview`입니다. */
    data class Transfer(
        val senderTripMemberId: String,
        val receiverTripMemberId: String,
        val currency: ExpenseCurrency,
        val amount: String,
    )
}
