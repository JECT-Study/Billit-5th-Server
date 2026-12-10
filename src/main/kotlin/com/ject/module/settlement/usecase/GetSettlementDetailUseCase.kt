package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.SettlementDetailResult
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.SettlementTargetExpense
import com.ject.module.settlement.implement.SettlementCalculator
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal

/**
 * 발행한 정산의 요약과 송금 관계를 조회합니다. 정산 확정의 응답(SETTLE-07)과 같은 모델입니다.
 *
 * 총액과 정산서 조회 대상은 저장하지 않으므로 포함 지출 스냅샷으로 다시 계산하고, 송금 관계는 저장한 값을 읽습니다.
 */
@Service
class GetSettlementDetailUseCase(
    private val tripRepository: TripRepository,
    private val settlementRepository: SettlementRepository,
    private val settlementStatementRepository: SettlementStatementRepository,
    private val settlementCalculator: SettlementCalculator,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)이 아니면 403입니다.
     * 2. 정산이 없거나, 이 여행의 정산이 아니거나, 논리 삭제됐거나, 발행 전 준비(`DRAFT`)이면 404입니다.
     * 3. 포함 지출 스냅샷을 [SettlementCalculator]로 계산해 총액과 정산서 조회 대상을 정합니다. 미리보기, 확정과 같은 계산 기준입니다.
     * 4. 정산서 조회 대상은 포함 지출의 결제자이거나 부담자인 참여자에서 탈퇴 회원을 뺀 것이며, 잔액이 0인 참여자도 담습니다.
     * 5. 송금 관계는 통화 순, 같으면 송금 관계 ID 순입니다. 송금인과 수령인이 모두 탈퇴한 관계는 뺍니다.
     *    정산이 취소(`CANCELED`)됐거나 수령인이 참여 중인 회원(`MEMBER`)이 아니면 수령을 확인할 수 없으며, 이미 확인한 시각은 그대로 반환합니다.
     *
     * 정산, 포함 지출과 송금 관계를 같은 시점으로 읽도록 `REPEATABLE READ` 읽기 전용 트랜잭션에서 조회하며 행을 잠그지 않습니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(
        memberId: Long,
        tripId: Long,
        settlementId: Long,
    ): SettlementDetailResult {
        tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val participants = tripRepository.findParticipants(tripId)
        if (participants.none { it.memberId == memberId && it.status == TripMemberStatus.MEMBER }) {
            throw BusinessException(CommonErrorCode.FORBIDDEN)
        }
        val settlement = settlementRepository.findSettlement(settlementId)
        if (settlement == null || settlement.tripId != tripId || settlement.isDeleted() || settlement.status == SettlementStatus.DRAFT) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        val settlementMethod = checkNotNull(settlement.settlementMethod)

        val expenses = settlementStatementRepository.findIncludedExpenses(settlementId)
        val calculation =
            settlementCalculator.calculateSnapshot(
                settlementMethod,
                expenses.map { expense ->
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
                },
            )
        val transfers = settlementStatementRepository.findTransfers(settlementId)

        val statuses = participants.associate { it.tripMemberId to it.status }
        val isWithdrawn = { tripMemberId: Long -> statuses[tripMemberId] == TripMemberStatus.WITHDRAWN }
        return SettlementDetailResult(
            settlementId = settlementId,
            tripId = tripId,
            status = settlement.status,
            settlementMethod = settlementMethod,
            expenseCount = expenses.size,
            createdAt = checkNotNull(settlement.createdAt),
            totals =
                calculation.totals.map {
                    SettlementDetailResult.Total(currency = it.currency, amount = BigDecimal.valueOf(it.amount, it.currency.fractionDigits))
                },
            hasDeletedRecords = settlement.recordsDeletedAt != null,
            tripMemberIds =
                calculation.balances
                    .map { it.tripMemberId }
                    .distinct()
                    .filterNot(isWithdrawn),
            transfers =
                transfers
                    .filterNot { isWithdrawn(it.senderTripMemberId) && isWithdrawn(it.receiverTripMemberId) }
                    .map {
                        val currency = ExpenseCurrency.valueOf(it.currency)
                        SettlementDetailResult.Transfer(
                            transferId = checkNotNull(it.id),
                            senderTripMemberId = it.senderTripMemberId,
                            receiverTripMemberId = it.receiverTripMemberId,
                            currency = currency,
                            amount = BigDecimal.valueOf(it.amount, currency.fractionDigits),
                            receivedAt = it.receivedAt,
                            isReceivable =
                                settlement.status != SettlementStatus.CANCELED &&
                                    statuses[it.receiverTripMemberId] == TripMemberStatus.MEMBER,
                        )
                    },
        )
    }
}
