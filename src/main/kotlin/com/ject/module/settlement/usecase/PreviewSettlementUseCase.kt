package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementPreviewResult
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.SettlementTargetExpense
import com.ject.module.settlement.implement.SettlementCalculator
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.util.UUID

/**
 * 정산 준비를 시작한 관리자가 정산 방식을 골라 대상 지출의 총액, 참여자별 잔액과 송금 관계를 발행 전에 확인합니다.
 *
 * 고른 정산 방식만 정산에 저장하고 계산 결과는 저장하지 않습니다. 확정할 때 저장한 방식으로 다시 계산합니다.
 */
@Service
class PreviewSettlementUseCase(
    private val tripRepository: TripRepository,
    private val settlementRepository: SettlementRepository,
    private val expenseRepository: ExpenseRepository,
    private val settlementCalculator: SettlementCalculator,
    private val clock: Clock,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)인 관리자가 아니면 403입니다.
     * 2. 정산 행을 잠그며, 정산이 없거나 이 여행의 정산이 아니면 404입니다.
     * 3. 잠금을 얻은 뒤의 서버 시각으로, 논리 삭제됐거나 `DRAFT`가 아니거나, 요청한 관리자가 시작한 준비가 아니거나, [lockToken]이 다르거나,
     *    만료 시각이 현재 시각 이하이면 409 `SETTLEMENT_PREPARATION_INVALID`입니다.
     * 4. 이 정산이 점유한 지출의 결제액과 부담액을 읽어 [settlementMethod]로 계산합니다. 지출에 저장된 금액만 쓰고 새 환율을 적용하지 않습니다.
     *    같은 조회 결과로 지출 내역을 결제 날짜 오름차순, 같으면 지출 ID 순으로 담습니다.
     *    정산 행을 잠근 동안에는 취소와 만료 정리가 점유를 풀지 못하고 점유된 지출은 수정하거나 삭제할 수 없으므로, 읽는 값이 계산 도중에 바뀌지 않습니다.
     * 5. 저장된 정산 방식이 [settlementMethod]와 다를 때만 정산 방식과 정산 통화(원화 통합은 KRW, 통화별은 없음)를 바꾸고 수정 시각을 기록합니다.
     *    준비 잠금의 만료 시각은 늦추지 않고, 포함 지출 연결과 송금 관계는 저장하지 않으며 정산을 발행하지 않습니다.
     *
     * 실패하면 정산 방식도 저장하지 않습니다. 대상 지출이 없거나 부담액 합계가 결제액과 다른 지출처럼 저장된 값이 어긋나 계산할 수 없으면 예외로 롤백합니다.
     */
    @Transactional
    fun preview(
        memberId: Long,
        tripId: Long,
        settlementId: Long,
        lockToken: UUID,
        settlementMethod: SettlementMethod,
    ): SettlementPreviewResult {
        tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val admin =
            tripRepository.findParticipants(tripId).firstOrNull {
                it.memberId == memberId && it.status == TripMemberStatus.MEMBER && it.role == TripMemberRole.ADMIN
            } ?: throw BusinessException(CommonErrorCode.FORBIDDEN)
        val settlement = settlementRepository.findSettlementForUpdate(settlementId)
        if (settlement == null || settlement.tripId != tripId) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        val now = clock.instant()
        val expiresAt = settlement.preparationLockExpiresAt
        if (settlement.isDeleted() ||
            settlement.status != SettlementStatus.DRAFT ||
            settlement.preparationLockOwnerTripMemberId != admin.tripMemberId ||
            settlement.preparationLockToken != lockToken ||
            expiresAt == null ||
            !expiresAt.isAfter(now)
        ) {
            throw BusinessException(SettlementErrorCode.PREPARATION_INVALID)
        }

        val expenseAmounts = expenseRepository.findExpenseAmountsBySettlementId(settlementId)
        val expenses =
            expenseAmounts.map { expense ->
                SettlementTargetExpense(
                    expenseId = expense.expenseId,
                    currency = expense.currency,
                    amount = expense.amount,
                    krwAmount = expense.krwAmount,
                    payerTripMemberId = expense.payerTripMemberId,
                    shares =
                        expense.shares.map {
                            SettlementTargetExpense.Share(tripMemberId = it.tripMemberId, amount = it.amount, krwAmount = it.krwAmount)
                        },
                )
            }
        val calculation = settlementCalculator.calculate(settlementMethod, expenses)

        if (settlement.settlementMethod != settlementMethod) {
            val settlementCurrency =
                when (settlementMethod) {
                    SettlementMethod.SINGLE_CURRENCY -> ExpenseCurrency.KRW.name
                    SettlementMethod.BY_CURRENCY -> null
                }
            settlementRepository.changeSettlementMethod(settlementId, settlementMethod, settlementCurrency, now)
        }

        val sharesByTripMemberId = calculation.shares.groupBy { it.tripMemberId }
        return SettlementPreviewResult(
            settlementId = settlementId,
            settlementMethod = settlementMethod,
            expenseCount = expenses.size,
            totals =
                calculation.totals.map {
                    SettlementPreviewResult.Total(
                        currency = it.currency,
                        amount = BigDecimal.valueOf(it.amount, it.currency.fractionDigits),
                        expenseCount = it.expenseCount,
                        amountKrw = BigDecimal.valueOf(it.krwAmount),
                    )
                },
            balances =
                calculation.balances.map {
                    val fractionDigits = it.currency.fractionDigits
                    SettlementPreviewResult.Balance(
                        tripMemberId = it.tripMemberId,
                        currency = it.currency,
                        paidAmount = BigDecimal.valueOf(it.paidAmount, fractionDigits),
                        shareAmount = BigDecimal.valueOf(it.shareAmount, fractionDigits),
                        balance = BigDecimal.valueOf(it.balance, fractionDigits),
                        shareDetails =
                            sharesByTripMemberId[it.tripMemberId].orEmpty().map { share ->
                                SettlementPreviewResult.ShareDetail(
                                    currency = share.currency,
                                    shareAmount = BigDecimal.valueOf(share.amount, share.currency.fractionDigits),
                                    shareAmountKrw = BigDecimal.valueOf(share.krwAmount),
                                )
                            },
                    )
                },
            transfers =
                calculation.transfers.map {
                    SettlementPreviewResult.Transfer(
                        senderTripMemberId = it.senderTripMemberId,
                        receiverTripMemberId = it.receiverTripMemberId,
                        currency = it.currency,
                        amount = BigDecimal.valueOf(it.amount, it.currency.fractionDigits),
                    )
                },
            expenses =
                expenseAmounts
                    .sortedWith(compareBy({ it.paidDate }, { it.expenseId }))
                    .map { expense ->
                        SettlementPreviewResult.Expense(
                            expenseId = expense.expenseId,
                            name = expense.name,
                            paidDate = expense.paidDate,
                            currency = expense.currency,
                            payerTripMemberId = expense.payerTripMemberId,
                            shares =
                                expense.shares.map {
                                    SettlementPreviewResult.Share(
                                        tripMemberId = it.tripMemberId,
                                        shareAmount = BigDecimal.valueOf(it.amount, expense.currency.fractionDigits),
                                        shareAmountKrw = BigDecimal.valueOf(it.krwAmount),
                                    )
                                },
                        )
                    },
        )
    }
}
