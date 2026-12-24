package com.ject.module.settlement.infra.persistence

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.FirstIssuedSettlementResult
import com.ject.module.settlement.domain.IncludedExpenseResult
import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementBalance
import com.ject.module.settlement.domain.SettlementStatementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.SettlementTotal
import com.ject.module.settlement.domain.Transfer
import com.ject.module.settlement.infra.persistence.jdsl.SettlementJdslRepository
import com.ject.module.settlement.infra.persistence.jpa.SettlementBalanceJpaRepository
import com.ject.module.settlement.infra.persistence.jpa.SettlementExpenseJpaRepository
import com.ject.module.settlement.infra.persistence.jpa.SettlementExpenseShareJpaRepository
import com.ject.module.settlement.infra.persistence.jpa.SettlementJpaRepository
import com.ject.module.settlement.infra.persistence.jpa.SettlementTotalJpaRepository
import com.ject.module.settlement.infra.persistence.jpa.TransferJpaRepository
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Repository

@Repository
class SettlementStatementRepositoryAdapter(
    private val settlementJdslRepository: SettlementJdslRepository,
    private val settlementJpaRepository: SettlementJpaRepository,
    private val transferJpaRepository: TransferJpaRepository,
    private val settlementExpenseJpaRepository: SettlementExpenseJpaRepository,
    private val settlementExpenseShareJpaRepository: SettlementExpenseShareJpaRepository,
    private val settlementTotalJpaRepository: SettlementTotalJpaRepository,
    private val settlementBalanceJpaRepository: SettlementBalanceJpaRepository,
) : SettlementStatementRepository {
    override fun findPublishedSettlements(
        tripId: Long,
        status: SettlementStatus?,
        offset: Int,
        limit: Int,
    ): List<Settlement> = settlementJdslRepository.findPublishedSettlements(tripId, status, offset, limit)

    override fun countPublishedSettlements(
        tripId: Long,
        status: SettlementStatus?,
    ): Long = settlementJdslRepository.countPublishedSettlements(tripId, status)

    /** 통화 코드를 문자열로 정렬하면 `CNY`, `EUR`, `JPY` 순이 되므로, ID 순으로 읽은 뒤 통화 선언 순으로 다시 정렬합니다. 정렬은 같은 통화 안의 ID 순서를 유지합니다. */
    override fun findTransfers(settlementId: Long): List<Transfer> =
        transferJpaRepository.findBySettlementIdOrderById(settlementId).sortedBy { ExpenseCurrency.valueOf(it.currency).ordinal }

    override fun findIncludedExpenses(settlementId: Long): List<IncludedExpenseResult> {
        val shares = settlementExpenseShareJpaRepository.findAllBySettlementId(settlementId).groupBy { it.settlementExpenseId }
        return settlementExpenseJpaRepository.findBySettlementIdOrderByPaidDateAscExpenseIdAsc(settlementId).map { expense ->
            IncludedExpenseResult(
                expenseId = expense.expenseId,
                name = expense.name,
                paidDate = expense.paidDate,
                paymentMethod = expense.paymentMethod,
                currency = ExpenseCurrency.valueOf(expense.currency),
                exchangeRate = expense.exchangeRate,
                amount = expense.amount,
                krwAmount = expense.krwAmount,
                payerTripMemberId = expense.payerTripMemberId,
                shares =
                    shares[expense.id].orEmpty().map {
                        IncludedExpenseResult.Share(tripMemberId = it.tripMemberId, amount = it.amount, krwAmount = it.krwAmount)
                    },
            )
        }
    }

    /** 통화 코드를 문자열로 정렬하면 통화 순이 되지 않으므로 통화 선언 순으로 정렬합니다. */
    override fun findTotals(settlementIds: Collection<Long>): List<SettlementTotal> {
        if (settlementIds.isEmpty()) {
            return emptyList()
        }
        return settlementTotalJpaRepository
            .findBySettlementIdIn(settlementIds)
            .sortedWith(compareBy({ it.settlementId }, { ExpenseCurrency.valueOf(it.currency) }))
    }

    override fun findBalances(settlementIds: Collection<Long>): List<SettlementBalance> {
        if (settlementIds.isEmpty()) {
            return emptyList()
        }
        return settlementBalanceJpaRepository
            .findBySettlementIdIn(settlementIds)
            .sortedWith(compareBy({ it.settlementId }, { it.tripMemberId }, { ExpenseCurrency.valueOf(it.currency) }))
    }

    override fun findSettlementsIncluding(
        tripMemberIds: Collection<Long>,
        status: SettlementStatus?,
        offset: Int,
        limit: Int,
    ): List<Settlement> {
        if (tripMemberIds.isEmpty()) {
            return emptyList()
        }
        return settlementJpaRepository.findIncluding(tripMemberIds, publishedStatuses(status), PageRequest.of(offset / limit, limit))
    }

    override fun countSettlementsIncluding(
        tripMemberIds: Collection<Long>,
        status: SettlementStatus?,
    ): Long {
        if (tripMemberIds.isEmpty()) {
            return 0
        }
        return settlementJpaRepository.countIncluding(tripMemberIds, publishedStatuses(status))
    }

    override fun findFirstIssuedSettlements(tripMemberIds: Collection<Long>): List<FirstIssuedSettlementResult> {
        if (tripMemberIds.isEmpty()) {
            return emptyList()
        }
        return settlementJpaRepository.findFirstIssuedIncluding(tripMemberIds, publishedStatuses(null))
    }

    private fun publishedStatuses(status: SettlementStatus?): List<SettlementStatus> =
        SettlementStatus.entries.filter { it != SettlementStatus.DRAFT && (status == null || it == status) }
}
