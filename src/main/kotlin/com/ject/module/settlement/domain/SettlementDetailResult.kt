package com.ject.module.settlement.domain

import com.ject.module.expense.domain.ExpenseCurrency
import java.math.BigDecimal
import java.time.Instant

/**
 * 발행한 정산의 요약과 송금 관계입니다. 금액은 [SettlementCalculation]의 최소 단위 정수를 통화 단위 금액으로 바꾼 값입니다.
 *
 * - [status]는 저장한 송금 관계가 있으면 `IN_PROGRESS`, 없으면 `COMPLETED`입니다. [transfers]에서 뺀 송금 관계도 셉니다. 이는 확정할 때의 규칙이며, 상세 조회에서 발행 후 취소한 정산은 `CANCELED`입니다.
 * - [expenseCount]는 정산에 포함한 지출 전체의 건수이고, [createdAt]은 정산을 확정해 발행한 시각입니다.
 * - [totals]는 정산 통화별 총액이며 통화 순입니다. 원화 통합이면 KRW 하나입니다.
 * - [hasDeletedRecords]는 탈퇴 회원의 기록을 일부 삭제한 정산인지입니다.
 * - [tripMemberIds]는 정산서 조회 대상으로, 포함한 지출의 결제자이거나 부담자인 참여자에서 탈퇴 회원을 뺀 것입니다.
 *   여행 참여자 ID 오름차순이며 잔액이 0인 참여자도 담습니다. 모두 탈퇴했으면 비어 있습니다.
 * - [transfers]는 통화 순이며 같은 통화 안에서는 송금 관계를 계산한 순서입니다. 금액이 0인 송금 관계는 없고, 모든 잔액이 0이면 비어 있습니다.
 *   송금인과 수령인이 모두 탈퇴한 송금 관계는 담지 않습니다.
 */
data class SettlementDetailResult(
    val settlementId: Long,
    val tripId: Long,
    val status: SettlementStatus,
    val settlementMethod: SettlementMethod,
    val expenseCount: Int,
    val createdAt: Instant,
    val totals: List<Total>,
    val hasDeletedRecords: Boolean,
    val tripMemberIds: List<Long>,
    val transfers: List<Transfer>,
) {
    data class Total(
        val currency: ExpenseCurrency,
        val amount: BigDecimal,
    )

    /**
     * [receivedAt]은 수령 확인 시각이며 아직 확인하지 않았으면 `null`입니다.
     * [isReceivable]은 수령을 확인할 수 있는 송금 관계인지입니다. 정산이 취소됐거나 수령인이 여행을 나갔거나 탈퇴했으면 false입니다.
     */
    data class Transfer(
        val transferId: Long,
        val senderTripMemberId: Long,
        val receiverTripMemberId: Long,
        val currency: ExpenseCurrency,
        val amount: BigDecimal,
        val receivedAt: Instant?,
        val isReceivable: Boolean,
    )
}
