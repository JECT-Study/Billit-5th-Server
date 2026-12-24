package com.ject.module.settlement.presentation

import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementStatementResult
import com.ject.module.settlement.presentation.response.SettlementDetailResponse
import com.ject.module.settlement.presentation.response.SettlementStatementResponse
import java.math.BigDecimal
import java.math.RoundingMode

internal fun methodType(settlementMethod: SettlementMethod): SettlementMethodType =
    when (settlementMethod) {
        SettlementMethod.SINGLE_CURRENCY -> SettlementMethodType.KRW_UNIFIED
        SettlementMethod.BY_CURRENCY -> SettlementMethodType.BY_CURRENCY
    }

/** 금액을 지출 API와 같은 소수점 2자리 문자열로 바꿉니다. 소수 자릿수가 2를 넘는 통화는 없으므로 반올림하지 않습니다. */
internal fun amount(value: BigDecimal): String = value.setScale(2, RoundingMode.UNNECESSARY).toPlainString()

/** 참여자별 정산서와 내 정산 상세의 응답은 같은 `Statement`입니다. */
internal fun SettlementStatementResult.toResponse(): SettlementStatementResponse {
    val statement = this
    return SettlementStatementResponse(
        settlementId = statement.settlementId.toString(),
        tripId = statement.tripId.toString(),
        tripName = statement.tripName,
        status = statement.status,
        settlementMethod = methodType(statement.settlementMethod),
        expenseCount = statement.expenseCount,
        createdAt = statement.createdAt,
        totals =
            statement.totals.map {
                SettlementStatementResponse.Total(
                    currency = it.currency,
                    amount = amount(it.amount),
                    expenseCount = it.expenseCount,
                )
            },
        hasDeletedRecords = statement.hasDeletedRecords,
        tripMemberId = statement.tripMemberId.toString(),
        participants =
            statement.participants.map {
                SettlementStatementResponse.Participant(
                    tripMemberId = it.tripMemberId.toString(),
                    tripNickname = it.tripNickname,
                    participantStatus = it.participantStatus,
                )
            },
        balances =
            statement.balances.map {
                SettlementStatementResponse.Balance(
                    tripMemberId = statement.tripMemberId.toString(),
                    currency = it.currency,
                    paidAmount = amount(it.paidAmount),
                    shareAmount = amount(it.shareAmount),
                    balance = amount(it.balance),
                )
            },
        transfers =
            statement.transfers.map {
                SettlementDetailResponse.Transfer(
                    transferId = it.transferId.toString(),
                    senderTripMemberId = it.senderTripMemberId.toString(),
                    receiverTripMemberId = it.receiverTripMemberId.toString(),
                    currency = it.currency,
                    amount = amount(it.amount),
                    receivedAt = it.receivedAt,
                    isReceivable = it.isReceivable,
                )
            },
        expenses =
            statement.expenses.map {
                SettlementStatementResponse.Expense(
                    expenseId = it.expenseId.toString(),
                    name = it.name,
                    paidDate = it.paidDate,
                    paymentMethod = it.paymentMethod,
                    currency = it.currency,
                    exchangeRate = amount(it.exchangeRate),
                    amount = amount(it.amount),
                    shareAmount = amount(it.shareAmount),
                    amountKrw = amount(it.amountKrw),
                    shareAmountKrw = amount(it.shareAmountKrw),
                    payerTripMemberId = it.payerTripMemberId.toString(),
                )
            },
    )
}
