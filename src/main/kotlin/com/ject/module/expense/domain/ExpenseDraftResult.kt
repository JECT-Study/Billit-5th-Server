package com.ject.module.expense.domain

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * 저장된 지출 임시저장본의 입력값입니다. 입력하지 않은 단일 값은 `null`, 배열은 빈 목록이며 [tripMemberIds]와 [items]는 저장 요청에서 받은 순서입니다.
 *
 * [savedAt]은 마지막으로 임시 저장한 시각이며, DB에 저장한 값을 다시 읽어 응답마다 같은 정밀도를 유지합니다.
 */
data class ExpenseDraftResult(
    val expenseDraftId: Long,
    val tripId: Long,
    val createdByTripMemberId: Long,
    val name: String,
    val splitType: SplitType,
    val currency: ExpenseCurrency?,
    val paidDate: LocalDate?,
    val paymentMethod: PaymentMethod?,
    val payerTripMemberId: Long?,
    val amount: BigDecimal?,
    val discountAmount: BigDecimal?,
    val exchangeRate: BigDecimal?,
    val exchangeRateSource: RateSource?,
    val exchangeRateProvider: String?,
    val exchangeRateBaseDate: LocalDate?,
    val tripMemberIds: List<Long>,
    val items: List<ExpenseDraftItem>,
    val savedAt: Instant,
)
