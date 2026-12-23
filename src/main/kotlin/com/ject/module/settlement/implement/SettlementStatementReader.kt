package com.ject.module.settlement.implement

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.member.domain.MemberRepository
import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementDetailResult
import com.ject.module.settlement.domain.SettlementStatementRepository
import com.ject.module.settlement.domain.SettlementStatementResult
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.SettlementTargetExpense
import com.ject.module.trip.domain.LeftParticipantNamePolicy
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripParticipantResult
import com.ject.module.trip.domain.WithdrawnParticipantNamePolicy
import org.springframework.stereotype.Component
import java.math.BigDecimal

/** 발행한 정산에서 참여자 한 명의 정산서를 만듭니다. 참여자별 정산서와 내 정산 상세가 함께 씁니다. */
@Component
class SettlementStatementReader(
    private val memberRepository: MemberRepository,
    private val settlementStatementRepository: SettlementStatementRepository,
    private val settlementCalculator: SettlementCalculator,
) {
    /**
     * [tripMemberId]가 포함 지출의 결제자도 부담자도 아니면 `null`입니다. 정산의 조회 권한은 호출하는 쪽이 먼저 확인합니다.
     *
     * - 잔액은 포함 지출 스냅샷을 [SettlementCalculator]로 계산한 그 참여자의 통화별 값입니다.
     * - 송금 관계는 그 참여자가 보내거나 받는 관계이며 통화 순, 같으면 송금 관계 ID 순입니다.
     *   정산이 취소(`CANCELED`)됐거나 수령인이 참여 중인 회원(`MEMBER`)이 아니면 수령을 확인할 수 없고, 이미 확인한 시각은 그대로 담습니다.
     * - 결제 상세는 포함 지출 전체를 결제 날짜 오름차순, 같으면 지출 ID 순으로 담으며 확정할 때의 지출 값을 씁니다.
     * - 표시 이름은 그 참여자, 송금 상대와 포함 지출의 결제자에게 붙이며, 나간 회원은 '나간 회원 N', 탈퇴 회원은 '탈퇴한 사용자 N'입니다.
     *
     * [participants]는 [settlement]의 여행 참여자 전체입니다. 같은 시점을 보려면 호출하는 쪽이 `REPEATABLE READ` 트랜잭션에서 부릅니다.
     */
    fun read(
        settlement: Settlement,
        tripName: String,
        participants: List<TripParticipantResult>,
        tripMemberId: Long,
    ): SettlementStatementResult? {
        val settlementId = checkNotNull(settlement.id)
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
        val balances = calculation.balances.filter { it.tripMemberId == tripMemberId }
        if (balances.isEmpty()) {
            return null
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
            WithdrawnParticipantNamePolicy.names(
                withdrawn.associate { it.tripMemberId to (it.memberId?.let { id -> withdrawnAts[id] } ?: it.guestWithdrawnAt) },
            )
        val leftNames =
            LeftParticipantNamePolicy.names(
                participants.map { LeftParticipantNamePolicy.Participant(it.tripMemberId, it.status, it.leftAt) },
            )
        val shownTripMemberIds =
            (
                listOf(tripMemberId) +
                    transfers.flatMap { listOf(it.senderTripMemberId, it.receiverTripMemberId) } +
                    expenses.map { it.payerTripMemberId }
            ).distinct().sorted()

        return SettlementStatementResult(
            settlementId = settlementId,
            tripId = settlement.tripId,
            tripName = tripName,
            status = settlement.status,
            settlementMethod = settlementMethod,
            expenseCount = expenses.size,
            createdAt = checkNotNull(settlement.createdAt),
            totals =
                calculation.totals.map {
                    SettlementDetailResult.Total(currency = it.currency, amount = amount(it.currency, it.amount))
                },
            hasDeletedRecords = settlement.recordsDeletedAt != null,
            tripMemberId = tripMemberId,
            participants =
                shownTripMemberIds.map {
                    val participant = participantsById.getValue(it)
                    SettlementStatementResult.Participant(
                        tripMemberId = it,
                        tripNickname =
                            when (participant.status) {
                                TripMemberStatus.MEMBER,
                                TripMemberStatus.GUEST,
                                -> checkNotNull(participant.tripNickname)

                                TripMemberStatus.LEFT -> leftNames.getValue(it)

                                TripMemberStatus.WITHDRAWN -> withdrawnNames.getValue(it)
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
                        payerTripMemberId = expense.payerTripMemberId,
                    )
                },
        )
    }

    private fun amount(
        currency: ExpenseCurrency,
        amount: Long,
    ): BigDecimal = BigDecimal.valueOf(amount, currency.fractionDigits)
}
