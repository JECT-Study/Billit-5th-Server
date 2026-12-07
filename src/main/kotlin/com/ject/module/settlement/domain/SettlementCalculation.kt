package com.ject.module.settlement.domain

import com.ject.module.expense.domain.ExpenseCurrency

/**
 * 정산 미리보기와 확정이 함께 쓰는 계산 결과입니다. 금액은 통화의 최소 단위 정수입니다.
 *
 * 원화 통합이면 [totals], [balances], [transfers]의 통화는 모두 KRW이고 금액은 원화입니다. 통화별이면 결제 통화마다 따로 계산한 값입니다.
 * 통화 순은 [ExpenseCurrency] 선언 순입니다.
 *
 * - [totals]는 통화별 총액, 원화 환산액과 지출 건수이며 통화 순입니다. 원화 통합이면 KRW 하나입니다.
 * - [balances]는 대상 지출(통화별이면 그 통화로 결제한 지출)의 결제자이거나 부담자인 참여자만 담고, 잔액이 0이어도 담습니다.
 *   여행 참여자 ID 오름차순이며 같은 참여자는 통화 순입니다.
 * - [shares]는 원화 통합에서만 담는 참여자의 결제 통화별 부담액이며 통화별 정산이면 비어 있습니다.
 *   결제 통화 금액이 0보다 큰 통화만 담으며, 원화 금액은 0일 수 있습니다. 여행 참여자 ID 오름차순이며 같은 참여자는 통화 순입니다.
 * - [transfers]는 통화 순이며 같은 통화 안에서는 송금 관계를 계산한 순서입니다. 금액이 0인 송금 관계는 없고, 모든 잔액이 0이면 비어 있습니다.
 */
data class SettlementCalculation(
    val totals: List<Total>,
    val balances: List<Balance>,
    val shares: List<Share>,
    val transfers: List<Transfer>,
) {
    /**
     * 원화 통합이면 대상 지출 전체의 합계이고, 통화별이면 [currency]로 결제한 지출의 합계입니다.
     *
     * [amount]는 [currency] 금액으로 더한 결제액 합계, [krwAmount]는 지출에 저장된 원화 환산액의 합계, [expenseCount]는 그 지출의 건수입니다.
     * 원화 통합은 두 금액이 모두 원화 합계이고 KRW로 결제한 지출은 원화 환산액이 결제액과 같으므로, [currency]가 KRW이면 [amount]와 [krwAmount]가 같습니다.
     */
    data class Total(
        val currency: ExpenseCurrency,
        val amount: Long,
        val krwAmount: Long,
        val expenseCount: Int,
    )

    /** [balance]는 [paidAmount]에서 [shareAmount]를 뺀 값입니다. 양수는 받을 돈, 음수는 보낼 돈입니다. */
    data class Balance(
        val tripMemberId: Long,
        val currency: ExpenseCurrency,
        val paidAmount: Long,
        val shareAmount: Long,
        val balance: Long,
    )

    /** 참여자가 [currency]로 결제한 지출에서 부담한 금액의 합계입니다. [amount]는 결제 통화 금액, [krwAmount]는 원화 금액입니다. */
    data class Share(
        val tripMemberId: Long,
        val currency: ExpenseCurrency,
        val amount: Long,
        val krwAmount: Long,
    )

    data class Transfer(
        val senderTripMemberId: Long,
        val receiverTripMemberId: Long,
        val currency: ExpenseCurrency,
        val amount: Long,
    )
}
