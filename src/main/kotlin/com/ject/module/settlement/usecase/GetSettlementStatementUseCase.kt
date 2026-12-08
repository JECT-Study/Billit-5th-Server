package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.member.domain.MemberRepository
import com.ject.module.settlement.domain.SettlementDetailResult
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatementRepository
import com.ject.module.settlement.domain.SettlementStatementResult
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.SettlementTargetExpense
import com.ject.module.settlement.implement.SettlementCalculator
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import com.ject.module.trip.domain.WithdrawnParticipantNamePolicy
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal

/**
 * 발행한 정산에서 여행 참여자 한 명의 정산서를 조회합니다. 비로그인 참여자의 정산서도 조회할 수 있습니다.
 *
 * 개인 정산서는 저장하지 않으므로 포함 지출 스냅샷으로 잔액을 다시 계산하고, 송금 관계는 저장한 값을 읽습니다.
 */
@Service
class GetSettlementStatementUseCase(
    private val tripRepository: TripRepository,
    private val memberRepository: MemberRepository,
    private val settlementRepository: SettlementRepository,
    private val settlementStatementRepository: SettlementStatementRepository,
    private val settlementCalculator: SettlementCalculator,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)이 아니면 403입니다.
     * 2. 정산이 없거나, 이 여행의 정산이 아니거나, 논리 삭제됐거나, 발행 전 준비(`DRAFT`)이면 404입니다.
     * 3. [tripMemberId]가 이 여행의 참여자가 아니거나 탈퇴 회원이면 404입니다. 탈퇴 회원의 정산서는 다른 참여자에게 보여 주지 않습니다.
     * 4. 포함 지출 스냅샷을 [SettlementCalculator]로 계산하며, 그 참여자가 포함 지출의 결제자도 부담자도 아니면 404입니다.
     * 5. 잔액은 그 참여자의 통화별 값이고, 송금 관계는 그 참여자가 보내거나 받는 관계를 통화 순, 같으면 송금 관계 ID 순으로 담습니다.
     *    정산이 취소(`CANCELED`)됐거나 수령인이 참여 중인 회원(`MEMBER`)이 아니면 수령을 확인할 수 없으며, 이미 확인한 시각은 그대로 반환합니다.
     * 6. 결제 상세는 포함 지출 전체를 결제 날짜 오름차순, 같으면 지출 ID 순으로 담으며 확정할 때의 지출 이름, 적용 환율과 금액을 씁니다.
     * 7. 참여자 표시 이름은 그 참여자와 송금 관계의 상대에게 붙이며, 탈퇴 회원은 여행 상세와 같은 '탈퇴한 사용자 N'입니다.
     *
     * 정산, 포함 지출, 송금 관계와 참여자를 같은 시점으로 읽도록 `REPEATABLE READ` 읽기 전용 트랜잭션에서 조회하며 행을 잠그지 않습니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(
        memberId: Long,
        tripId: Long,
        settlementId: Long,
        tripMemberId: Long,
    ): SettlementStatementResult {
        val tripName = tripRepository.findTripName(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val participants = tripRepository.findParticipants(tripId)
        if (participants.none { it.memberId == memberId && it.status == TripMemberStatus.MEMBER }) {
            throw BusinessException(CommonErrorCode.FORBIDDEN)
        }
        val settlement = settlementRepository.findSettlement(settlementId)
        if (settlement == null || settlement.tripId != tripId || settlement.isDeleted() || settlement.status == SettlementStatus.DRAFT) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        val target = participants.firstOrNull { it.tripMemberId == tripMemberId }
        if (target == null || target.status == TripMemberStatus.WITHDRAWN) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        val settlementMethod = checkNotNull(settlement.settlementMethod)

        val expenses = settlementStatementRepository.findIncludedExpenses(settlementId)
        val calculation =
            settlementCalculator.calculate(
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
        val balances = calculation.balances.filter { it.tripMemberId == tripMemberId }
        if (balances.isEmpty()) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        val transfers =
            settlementStatementRepository
                .findTransfers(settlementId)
                .filter { it.senderTripMemberId == tripMemberId || it.receiverTripMemberId == tripMemberId }

        val participantsById = participants.associateBy { it.tripMemberId }
        val withdrawn = participants.filter { it.status == TripMemberStatus.WITHDRAWN }
        val withdrawnAts =
            memberRepository.findWithdrawnMembers(withdrawn.mapNotNull { it.memberId }).associate { it.memberId to it.withdrawnAt }
        val withdrawnNames =
            WithdrawnParticipantNamePolicy.names(withdrawn.associate { it.tripMemberId to it.memberId?.let { id -> withdrawnAts[id] } })
        val shownTripMemberIds =
            (listOf(tripMemberId) + transfers.flatMap { listOf(it.senderTripMemberId, it.receiverTripMemberId) }).distinct().sorted()

        return SettlementStatementResult(
            settlementId = settlementId,
            tripId = tripId,
            tripName = tripName,
            status = settlement.status,
            settlementMethod = settlementMethod,
            expenseCount = expenses.size,
            createdAt = checkNotNull(settlement.createdAt),
            totals =
                calculation.totals.map {
                    SettlementDetailResult.Total(currency = it.currency, amount = amount(it.currency, it.amount))
                },
            tripMemberId = tripMemberId,
            participants =
                shownTripMemberIds.map {
                    val participant = participantsById.getValue(it)
                    SettlementStatementResult.Participant(
                        tripMemberId = it,
                        tripNickname =
                            if (participant.status == TripMemberStatus.WITHDRAWN) {
                                withdrawnNames.getValue(it)
                            } else {
                                checkNotNull(participant.tripNickname)
                            },
                        participantStatus = participant.status,
                    )
                },
            balances =
                balances.map {
                    SettlementStatementResult.Balance(
                        currency = it.currency,
                        paidAmount = amount(it.currency, it.paidAmount),
                        shareAmount = amount(it.currency, it.shareAmount),
                        balance = amount(it.currency, it.balance),
                    )
                },
            transfers =
                transfers.map {
                    val currency = ExpenseCurrency.valueOf(it.currency)
                    SettlementDetailResult.Transfer(
                        transferId = checkNotNull(it.id),
                        senderTripMemberId = it.senderTripMemberId,
                        receiverTripMemberId = it.receiverTripMemberId,
                        currency = currency,
                        amount = amount(currency, it.amount),
                        receivedAt = it.receivedAt,
                        isReceivable =
                            settlement.status != SettlementStatus.CANCELED &&
                                participantsById[it.receiverTripMemberId]?.status == TripMemberStatus.MEMBER,
                    )
                },
            expenses =
                expenses.map { expense ->
                    val share = expense.shares.firstOrNull { it.tripMemberId == tripMemberId }
                    SettlementStatementResult.Expense(
                        expenseId = expense.expenseId,
                        name = expense.name,
                        paidDate = expense.paidDate,
                        paymentMethod = expense.paymentMethod,
                        currency = expense.currency,
                        exchangeRate = expense.exchangeRate,
                        amount = amount(expense.currency, expense.amount),
                        shareAmount = amount(expense.currency, share?.amount ?: 0L),
                        amountKrw = amount(ExpenseCurrency.KRW, expense.krwAmount),
                        shareAmountKrw = amount(ExpenseCurrency.KRW, share?.krwAmount ?: 0L),
                    )
                },
        )
    }

    private fun amount(
        currency: ExpenseCurrency,
        amount: Long,
    ): BigDecimal = BigDecimal.valueOf(amount, currency.fractionDigits)
}
