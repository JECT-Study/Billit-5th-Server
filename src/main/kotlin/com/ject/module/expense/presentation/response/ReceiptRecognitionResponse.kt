package com.ject.module.expense.presentation.response

import com.ject.module.expense.domain.ExpenseCurrency
import java.time.LocalDate

/**
 * 명세의 `RecognitionResult`입니다. 읽지 못한 값은 `null`, 읽은 품목이 없으면 [items]는 빈 목록입니다.
 * [amount]는 할인을 모두 적용한 결제 총금액으로, 앱이 지출 요청의 `amount`에 그대로 넣습니다.
 */
data class ReceiptRecognitionResponse(
    val name: String?,
    val paidDate: LocalDate?,
    val currency: ExpenseCurrency?,
    val amount: String?,
    val discountAmount: String?,
    val items: List<Item>,
) {
    /** 명세의 `RecognizedItem`입니다. */
    data class Item(
        val name: String?,
        val originalName: String?,
        val amount: String?,
        val discountAmount: String?,
    )
}
