package com.ject.module.settlement.domain

import com.ject.module.expense.domain.ExpenseCurrency
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 발행 전에 확인하는 정산 계산 결과입니다. [SettlementCalculation]의 최소 단위 정수를 통화 단위 금액으로 바꾼 값이며 순서는 그대로입니다.
 *
 * [expenseCount]는 대상 지출 전체의 건수입니다. 원화 통합이면 [totals], [balances], [transfers]의 통화는 모두 KRW입니다.
 * [expenses]는 대상 지출 전체이며 정산 방식과 관계없이 같고, 결제 날짜 오름차순, 같으면 지출 ID 순입니다.
 */
data class SettlementPreviewResult(
    val settlementId: Long,
    val settlementMethod: SettlementMethod,
    val expenseCount: Int,
    val totals: List<Total>,
    val balances: List<Balance>,
    val transfers: List<Transfer>,
    val expenses: List<Expense>,
) {
    /** [amount]는 [currency] 금액의 총액, [amountKrw]는 그 총액에 들어간 지출의 원화 환산액 합계, [expenseCount]는 그 지출의 건수입니다. */
    data class Total(
        val currency: ExpenseCurrency,
        val amount: BigDecimal,
        val expenseCount: Int,
        val amountKrw: BigDecimal,
    )

    /**
     * [balance]는 [paidAmount]에서 [shareAmount]를 뺀 값입니다. 양수는 받을 돈, 음수는 보낼 돈입니다.
     *
     * [shareDetails]는 원화 통합일 때 채우는 결제 통화별 부담액입니다. 결제 통화 부담액이 0보다 큰 통화만 담습니다. 담을 통화가 없거나 통화별 정산이면 빈 목록입니다.
     */
    data class Balance(
        val tripMemberId: Long,
        val currency: ExpenseCurrency,
        val paidAmount: BigDecimal,
        val shareAmount: BigDecimal,
        val balance: BigDecimal,
        val shareDetails: List<ShareDetail>,
    )

    /** 참여자가 [currency]로 결제한 지출에서 부담한 금액입니다. [shareAmount]는 결제 통화 금액, [shareAmountKrw]는 원화 금액입니다. */
    data class ShareDetail(
        val currency: ExpenseCurrency,
        val shareAmount: BigDecimal,
        val shareAmountKrw: BigDecimal,
    )

    /** 대상 지출 한 건입니다. [shares]는 지출에 저장된 부담액 행이며 여행 참여자 ID 오름차순입니다. */
    data class Expense(
        val expenseId: Long,
        val name: String,
        val paidDate: LocalDate,
        val currency: ExpenseCurrency,
        val payerTripMemberId: Long,
        val shares: List<Share>,
    )

    /** [shareAmount]는 결제 통화 부담액, [shareAmountKrw]는 원화 부담액입니다. */
    data class Share(
        val tripMemberId: Long,
        val shareAmount: BigDecimal,
        val shareAmountKrw: BigDecimal,
    )

    data class Transfer(
        val senderTripMemberId: Long,
        val receiverTripMemberId: Long,
        val currency: ExpenseCurrency,
        val amount: BigDecimal,
    )
}
