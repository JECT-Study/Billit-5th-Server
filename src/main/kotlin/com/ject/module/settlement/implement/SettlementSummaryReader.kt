package com.ject.module.settlement.implement

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementListResult
import com.ject.module.settlement.domain.SettlementStatementRepository
import org.springframework.stereotype.Component
import java.math.BigDecimal

/** 발행한 정산들의 목록 항목을 만듭니다. 여행 정산 목록과 내 정산 목록이 함께 씁니다. */
@Component
class SettlementSummaryReader(
    private val settlementStatementRepository: SettlementStatementRepository,
) {
    /**
     * [settlements]의 순서대로 건수, 총액과 송금 총액을 만듭니다. 송금 총액은 [senderTripMemberIds]의 잔액 중 보낼 금액입니다.
     *
     * 모두 확정할 때 저장한 값이라 탈퇴 회원의 기록을 지워도 바뀌지 않습니다.
     * 정산 수와 관계없이 조회는 두 번입니다. 같은 시점을 보려면 호출하는 쪽이 `REPEATABLE READ` 트랜잭션에서 부릅니다.
     */
    fun read(
        settlements: List<Settlement>,
        senderTripMemberIds: Collection<Long>,
    ): List<SettlementListResult.Item> {
        val settlementIds = settlements.map { checkNotNull(it.id) }
        val totals = settlementStatementRepository.findTotals(settlementIds).groupBy { it.settlementId }
        val balances =
            settlementStatementRepository
                .findBalances(settlementIds)
                .filter { it.tripMemberId in senderTripMemberIds }
                .groupBy { it.settlementId }

        return settlements.map { settlement ->
            val settlementId = checkNotNull(settlement.id)
            val settlementTotals = totals[settlementId].orEmpty()
            SettlementListResult.Item(
                settlementId = settlementId,
                tripId = settlement.tripId,
                status = settlement.status,
                settlementMethod = checkNotNull(settlement.settlementMethod),
                expenseCount = settlementTotals.sumOf { it.expenseCount },
                createdAt = checkNotNull(settlement.createdAt),
                totals = settlementTotals.map { amount(it.currency, it.amount) },
                mySendTotals = balances[settlementId].orEmpty().filter { it.balance < 0 }.map { amount(it.currency, -it.balance) },
            )
        }
    }

    private fun amount(
        currencyCode: String,
        amount: Long,
    ): SettlementListResult.CurrencyAmount {
        val currency = ExpenseCurrency.valueOf(currencyCode)
        return SettlementListResult.CurrencyAmount(currency = currency, amount = BigDecimal.valueOf(amount, currency.fractionDigits))
    }
}
