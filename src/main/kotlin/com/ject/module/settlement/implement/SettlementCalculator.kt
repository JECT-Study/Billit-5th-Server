package com.ject.module.settlement.implement

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.SettlementCalculation
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementTargetExpense
import org.springframework.stereotype.Component

/**
 * 정산 대상 지출의 총액, 참여자별 잔액, 결제 통화별 부담액과 송금 관계를 계산합니다. DB를 읽거나 쓰지 않습니다.
 *
 * - 잔액은 결제한 금액 합계에서 부담액 합계를 뺀 값입니다. 양수는 받을 돈, 음수는 보낼 돈입니다.
 * - 원화 통합은 지출과 부담액의 원화 금액으로 계산하고 통화는 KRW 하나입니다. 참여자의 결제 통화별 부담액도 함께 계산합니다.
 *   통화별은 결제 통화 금액으로 통화마다 따로 계산하고, 서로 다른 통화를 상계하지 않습니다.
 * - 총액은 참여자별 결제액의 합계입니다. 총액의 원화 환산액과 지출 건수는 잔액이 아니라 그 총액에 들어간 지출로 계산합니다.
 * - 저장된 금액을 더하고 빼기만 합니다. 다시 나누거나 환산하거나 반올림하지 않습니다.
 * - 송금 관계는 통화마다 [TransferCalculator]로 계산합니다.
 */
@Component
class SettlementCalculator(
    private val transferCalculator: TransferCalculator,
) {
    /**
     * 1. 지출이 한 건도 없으면 실패합니다.
     * 2. 부담자가 없는 지출이 있으면 실패합니다. 0원인 지출도 부담자가 있어야 합니다.
     * 3. 정산 방식과 관계없이, 부담액 합계가 결제액과 다르거나 원화 부담액 합계가 원화 결제액과 다른 지출이 있으면 실패합니다.
     *    지출마다 두 합계가 같으므로 통화별 잔액 합계는 0입니다.
     *
     * 금액은 0 이상이고, 한 지출의 부담자는 겹치지 않는다고 가정합니다. 지출을 저장할 때 확인하는 조건입니다.
     * 결제 통화 부담액이 0이면 원화 부담액도 0이라고 가정합니다.
     * 같은 지출이 두 번 들어오지 않는다고 가정합니다. 대상 지출을 조회하는 쪽이 지켜야 하는 조건입니다.
     * 지출과 부담액의 입력 순서는 결과에 영향을 주지 않습니다.
     */
    fun calculate(
        settlementMethod: SettlementMethod,
        expenses: List<SettlementTargetExpense>,
    ): SettlementCalculation {
        require(expenses.isNotEmpty()) { "정산할 지출이 없습니다." }
        for (expense in expenses) {
            require(expense.shares.isNotEmpty()) { "지출의 부담자가 없습니다. expenseId=${expense.expenseId}" }
            require(
                expense.shares.sumOf { it.amount } == expense.amount &&
                    expense.shares.sumOf { it.krwAmount } == expense.krwAmount,
            ) { "지출의 부담액 합계가 결제액과 다릅니다. expenseId=${expense.expenseId}" }
        }
        return compute(settlementMethod, expenses, withTransfers = true)
    }

    /**
     * 발행된 정산의 포함 지출 스냅샷으로 총액, 잔액과 결제 통화별 부담액을 계산합니다. 송금 관계는 계산하지 않고 빈 목록입니다.
     *
     * 탈퇴 회원의 기록을 지운 정산은 지출이 없거나 부담액 합계가 결제액과 다를 수 있어 [calculate]의 검증을 하지 않습니다.
     * 송금 관계는 확정할 때 저장한 값을 조회하는 쪽이 따로 읽습니다.
     */
    fun calculateSnapshot(
        settlementMethod: SettlementMethod,
        expenses: List<SettlementTargetExpense>,
    ): SettlementCalculation = compute(settlementMethod, expenses, withTransfers = false)

    private fun compute(
        settlementMethod: SettlementMethod,
        expenses: List<SettlementTargetExpense>,
        withTransfers: Boolean,
    ): SettlementCalculation {
        val paidAmounts = mutableMapOf<ParticipantCurrency, Long>()
        val shareAmounts = mutableMapOf<ParticipantCurrency, Long>()
        for (expense in expenses) {
            when (settlementMethod) {
                SettlementMethod.SINGLE_CURRENCY -> {
                    paidAmounts.merge(ParticipantCurrency(expense.payerTripMemberId, ExpenseCurrency.KRW), expense.krwAmount, Long::plus)
                    for (share in expense.shares) {
                        shareAmounts.merge(ParticipantCurrency(share.tripMemberId, ExpenseCurrency.KRW), share.krwAmount, Long::plus)
                    }
                }

                SettlementMethod.BY_CURRENCY -> {
                    paidAmounts.merge(ParticipantCurrency(expense.payerTripMemberId, expense.currency), expense.amount, Long::plus)
                    for (share in expense.shares) {
                        shareAmounts.merge(ParticipantCurrency(share.tripMemberId, expense.currency), share.amount, Long::plus)
                    }
                }
            }
        }
        val balances =
            (paidAmounts.keys + shareAmounts.keys).sortedWith(PARTICIPANT_CURRENCY_ORDER).map {
                val paidAmount = paidAmounts.getOrDefault(it, 0L)
                val shareAmount = shareAmounts.getOrDefault(it, 0L)
                SettlementCalculation.Balance(
                    tripMemberId = it.tripMemberId,
                    currency = it.currency,
                    paidAmount = paidAmount,
                    shareAmount = shareAmount,
                    balance = paidAmount - shareAmount,
                )
            }

        val balancesByCurrency = balances.groupBy { it.currency }.toSortedMap()
        val expensesByCurrency =
            when (settlementMethod) {
                SettlementMethod.SINGLE_CURRENCY -> mapOf(ExpenseCurrency.KRW to expenses)
                SettlementMethod.BY_CURRENCY -> expenses.groupBy { it.currency }
            }
        val totals =
            balancesByCurrency.map { (currency, currencyBalances) ->
                val currencyExpenses = expensesByCurrency.getValue(currency)
                SettlementCalculation.Total(
                    currency = currency,
                    amount = currencyBalances.sumOf { it.paidAmount },
                    krwAmount = currencyExpenses.sumOf { it.krwAmount },
                    expenseCount = currencyExpenses.size,
                )
            }
        val transfers =
            if (withTransfers) {
                balancesByCurrency.flatMap { (currency, currencyBalances) ->
                    transferCalculator.calculate(currency, currencyBalances.associate { it.tripMemberId to it.balance })
                }
            } else {
                emptyList()
            }
        val shares =
            when (settlementMethod) {
                SettlementMethod.SINGLE_CURRENCY -> sharesByPaymentCurrency(expenses)
                SettlementMethod.BY_CURRENCY -> emptyList()
            }

        return SettlementCalculation(totals = totals, balances = balances, shares = shares, transfers = transfers)
    }

    /** 참여자가 결제 통화마다 부담한 금액과 그 원화 금액의 합계입니다. 결제 통화 금액의 합계가 0인 통화는 담지 않습니다. */
    private fun sharesByPaymentCurrency(expenses: List<SettlementTargetExpense>): List<SettlementCalculation.Share> {
        val amounts = mutableMapOf<ParticipantCurrency, Long>()
        val krwAmounts = mutableMapOf<ParticipantCurrency, Long>()
        for (expense in expenses) {
            for (share in expense.shares) {
                val participantCurrency = ParticipantCurrency(share.tripMemberId, expense.currency)
                amounts.merge(participantCurrency, share.amount, Long::plus)
                krwAmounts.merge(participantCurrency, share.krwAmount, Long::plus)
            }
        }
        return amounts.filterValues { it > 0L }.keys.sortedWith(PARTICIPANT_CURRENCY_ORDER).map {
            SettlementCalculation.Share(
                tripMemberId = it.tripMemberId,
                currency = it.currency,
                amount = amounts.getValue(it),
                krwAmount = krwAmounts.getValue(it),
            )
        }
    }

    /** 금액을 합산하는 단위인 참여자와 통화의 조합입니다. */
    private data class ParticipantCurrency(
        val tripMemberId: Long,
        val currency: ExpenseCurrency,
    )

    companion object {
        /** 여행 참여자 ID 오름차순, 같은 참여자면 [ExpenseCurrency] 선언 순입니다. */
        private val PARTICIPANT_CURRENCY_ORDER = compareBy<ParticipantCurrency>({ it.tripMemberId }, { it.currency })
    }
}
