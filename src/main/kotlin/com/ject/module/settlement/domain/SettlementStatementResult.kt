package com.ject.module.settlement.domain

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.trip.domain.TripMemberStatus
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * 발행한 정산에서 참여자 [tripMemberId] 한 명의 정산서입니다. 금액은 통화 단위 금액입니다.
 *
 * - [totals]와 [expenseCount]는 정산 전체의 값입니다. [hasDeletedRecords]는 탈퇴 회원의 기록을 일부 삭제한 정산인지입니다.
 * - [participants]는 정산서 참여자, [transfers]의 송금인과 수령인, [expenses]의 결제자이며 여행 참여자 ID 오름차순입니다.
 * - [balances]는 그 참여자의 통화별 결제액, 부담액과 잔액이며 통화 순입니다.
 * - [transfers]는 그 참여자가 보내거나 받는 송금 관계이며 통화 순, 같으면 송금 관계 ID 순입니다.
 * - [expenses]는 정산에 포함한 지출 전체이며 결제 날짜 오름차순, 같으면 지출 ID 순입니다. 그 참여자가 부담하지 않은 지출의 부담액은 0입니다.
 */
data class SettlementStatementResult(
    val settlementId: Long,
    val tripId: Long,
    val tripName: String,
    val status: SettlementStatus,
    val settlementMethod: SettlementMethod,
    val expenseCount: Int,
    val createdAt: Instant,
    val totals: List<Total>,
    val hasDeletedRecords: Boolean,
    val tripMemberId: Long,
    val participants: List<Participant>,
    val balances: List<Balance>,
    val transfers: List<SettlementDetailResult.Transfer>,
    val expenses: List<Expense>,
) {
    /** [expenseCount]는 정산을 확정할 때 [currency]의 총액에 들어간 지출 건수입니다. */
    data class Total(
        val currency: ExpenseCurrency,
        val amount: BigDecimal,
        val expenseCount: Int,
    )

    /** [tripNickname]은 나간 회원이면 '나간 회원 N', 탈퇴 회원이면 '탈퇴한 사용자 N'입니다. */
    data class Participant(
        val tripMemberId: Long,
        val tripNickname: String,
        val participantStatus: TripMemberStatus,
    )

    /** [balance]는 [paidAmount]에서 [shareAmount]를 뺀 값입니다. 양수는 받을 돈, 음수는 보낼 돈입니다. */
    data class Balance(
        val currency: ExpenseCurrency,
        val paidAmount: BigDecimal,
        val shareAmount: BigDecimal,
        val balance: BigDecimal,
    )

    /** [amount]와 [shareAmount]는 결제 통화 금액, [amountKrw]와 [shareAmountKrw]는 지출에 저장한 원화 금액입니다. [payerTripMemberId]는 확정할 때의 결제자입니다. */
    data class Expense(
        val expenseId: Long,
        val name: String,
        val paidDate: LocalDate,
        val paymentMethod: PaymentMethod,
        val currency: ExpenseCurrency,
        val exchangeRate: BigDecimal,
        val amount: BigDecimal,
        val shareAmount: BigDecimal,
        val amountKrw: BigDecimal,
        val shareAmountKrw: BigDecimal,
        val payerTripMemberId: Long,
    )
}
