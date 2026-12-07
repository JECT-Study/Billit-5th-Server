package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.settlement.domain.SettlementListResult
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementStatementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal

/** 여행에서 발행한 정산을 페이지 단위로 조회합니다. 발행 전 준비(`DRAFT`)와 논리 삭제한 정산은 포함하지 않습니다. */
@Service
class ListTripSettlementsUseCase(
    private val tripRepository: TripRepository,
    private val settlementStatementRepository: SettlementStatementRepository,
    private val expenseRepository: ExpenseRepository,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)이 아니면 403입니다.
     * 2. 발행한 정산을 발행 시각의 역순, 같으면 정산 ID의 역순으로 정렬해 페이지로 나눕니다. [status]가 있으면 그 정산 상태로 거릅니다.
     * 3. 총액은 포함 지출로 계산합니다. 원화 통합이면 원화 환산액을 더한 KRW 하나, 통화별이면 결제 통화마다 결제액을 더합니다.
     * 4. 내 송금 총액은 요청자가 송금인인 송금 관계를 통화별로 더하며 수령 확인한 송금도 더합니다. 받을 돈과 상계하지 않습니다.
     *
     * 전체 건수, 페이지 항목과 금액이 같은 시점의 데이터를 보도록 `REPEATABLE READ` 읽기 전용 트랜잭션 하나로 조회합니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(
        memberId: Long,
        tripId: Long,
        status: SettlementStatus?,
        page: Int,
        size: Int,
    ): SettlementListResult {
        tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val me =
            tripRepository.findParticipants(tripId).firstOrNull { it.memberId == memberId && it.status == TripMemberStatus.MEMBER }
                ?: throw BusinessException(CommonErrorCode.FORBIDDEN)

        val offset = page.toLong() * size
        val totalElements = settlementStatementRepository.countPublishedSettlements(tripId, status)
        // 조회 시작 위치가 전체 건수 이상이거나 JPA가 받는 Int 범위를 넘으면 꺼낼 정산이 없으므로 조회하지 않습니다.
        val settlements =
            if (offset >= totalElements || offset > Int.MAX_VALUE) {
                emptyList()
            } else {
                settlementStatementRepository.findPublishedSettlements(tripId, status, offset.toInt(), size)
            }
        val settlementIds = settlements.map { checkNotNull(it.id) }
        val expenseTotals = expenseRepository.findIncludedExpenseTotals(settlementIds).groupBy { it.settlementId }
        val sendTotals = settlementStatementRepository.findSendTotals(settlementIds, listOf(me.tripMemberId)).groupBy { it.settlementId }

        return SettlementListResult(
            items =
                settlements.map { settlement ->
                    val settlementId = checkNotNull(settlement.id)
                    val settlementMethod = checkNotNull(settlement.settlementMethod)
                    val currencyTotals = expenseTotals[settlementId].orEmpty()
                    val totals =
                        when (settlementMethod) {
                            SettlementMethod.SINGLE_CURRENCY -> {
                                listOf(amount(ExpenseCurrency.KRW, currencyTotals.sumOf { it.krwAmount }))
                            }

                            SettlementMethod.BY_CURRENCY -> {
                                currencyTotals.sortedBy { it.currency }.map { amount(it.currency, it.amount) }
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
                            sendTotals[settlementId]
                                .orEmpty()
                                .map { amount(ExpenseCurrency.valueOf(it.currency), it.amount) }
                                .sortedBy { it.currency },
                    )
                },
            totalElements = totalElements,
            hasNext = offset + size < totalElements,
        )
    }

    private fun amount(
        currency: ExpenseCurrency,
        amount: Long,
    ): SettlementListResult.CurrencyAmount =
        SettlementListResult.CurrencyAmount(currency = currency, amount = BigDecimal.valueOf(amount, currency.fractionDigits))
}
