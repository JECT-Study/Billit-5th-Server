package com.ject.module.settlement.implement

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementListResult
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementStatementRepository
import org.springframework.stereotype.Component
import java.math.BigDecimal

/** 발행한 정산들의 목록 항목을 만듭니다. 여행 정산 목록과 내 정산 목록이 함께 씁니다. */
@Component
class SettlementSummaryReader(
    private val settlementStatementRepository: SettlementStatementRepository,
) {
    /**
     * [settlements]의 순서대로 건수, 총액과 송금 총액을 만듭니다. 송금 총액은 송금인이 [senderTripMemberIds] 중 하나인 송금 관계를 더하며, 일부 기록을 삭제한 정산이면 `null`입니다.
     *
     * 총액은 포함 지출 스냅샷으로 계산하며, 원화 통합이면 원화 환산액을 더한 KRW 하나, 통화별이면 결제 통화마다 결제액을 더합니다.
     * 정산 수와 관계없이 조회는 두 번입니다. 같은 시점을 보려면 호출하는 쪽이 `REPEATABLE READ` 트랜잭션에서 부릅니다.
     */
    fun read(
        settlements: List<Settlement>,
        senderTripMemberIds: Collection<Long>,
    ): List<SettlementListResult.Item> {
        val settlementIds = settlements.map { checkNotNull(it.id) }
        val expenseTotals = settlementStatementRepository.findIncludedExpenseTotals(settlementIds).groupBy { it.settlementId }
        val sendTotals = settlementStatementRepository.findSendTotals(settlementIds, senderTripMemberIds).groupBy { it.settlementId }

        return settlements.map { settlement ->
            val settlementId = checkNotNull(settlement.id)
            val settlementMethod = checkNotNull(settlement.settlementMethod)
            val currencyTotals = expenseTotals[settlementId].orEmpty()
            val totals =
                when (settlementMethod) {
                    SettlementMethod.SINGLE_CURRENCY -> {
                        listOf(amount(ExpenseCurrency.KRW, currencyTotals.sumOf { it.krwAmount }))
                    }

                    SettlementMethod.BY_CURRENCY -> {
                        currencyTotals.map { amount(ExpenseCurrency.valueOf(it.currency), it.amount) }.sortedBy { it.currency }
                    }
                }
            SettlementListResult.Item(
                settlementId = settlementId,
                tripId = settlement.tripId,
                status = settlement.status,
                settlementMethod = settlementMethod,
                expenseCount = currencyTotals.sumOf { it.expenseCount }.toInt(),
                createdAt = checkNotNull(settlement.createdAt),
                totals = totals,
                mySendTotals =
                    if (settlement.recordsDeletedAt != null) {
                        null
                    } else {
                        sendTotals[settlementId]
                            .orEmpty()
                            .map { amount(ExpenseCurrency.valueOf(it.currency), it.amount) }
                            .sortedBy { it.currency }
                    },
            )
        }
    }

    private fun amount(
        currency: ExpenseCurrency,
        amount: Long,
    ): SettlementListResult.CurrencyAmount =
        SettlementListResult.CurrencyAmount(currency = currency, amount = BigDecimal.valueOf(amount, currency.fractionDigits))
}
