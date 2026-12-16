package com.ject.module.expense.presentation.response

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.expense.domain.RateSource
import com.ject.module.expense.presentation.ExpenseSplitType
import java.time.Instant
import java.time.LocalDate

/** 명세의 `ExpenseDraft`입니다. 입력하지 않은 단일 필드는 `null`, 배열은 빈 배열로 응답합니다. [savedAt]은 마지막으로 임시 저장한 시각입니다. */
data class ExpenseDraftResponse(
    val expenseDraftId: String,
    val tripId: String,
    val name: String,
    val splitType: ExpenseSplitType,
    val currency: ExpenseCurrency?,
    val paidDate: LocalDate?,
    val paymentMethod: PaymentMethod?,
    val payerTripMemberId: String?,
    val amount: String?,
    val discountAmount: String?,
    val exchangeRate: String?,
    val exchangeRateSource: RateSource?,
    val exchangeRateProvider: String?,
    val exchangeRateBaseDate: LocalDate?,
    val tripMemberIds: List<String>,
    val items: List<Item>,
    val savedAt: Instant,
) {
    /** 명세의 `ExpenseDraftItem`입니다. */
    data class Item(
        val name: String?,
        val originalName: String?,
        val amount: String?,
        val discountAmount: String?,
        val tripMemberIds: List<String>,
    )
}
