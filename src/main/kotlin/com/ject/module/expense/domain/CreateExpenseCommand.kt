package com.ject.module.expense.domain

import java.math.BigDecimal
import java.time.LocalDate

/**
 * 지출 생성과 수정이 함께 쓰는 입력입니다. 수정은 입력 전체를 다시 받아 생성과 같은 기준으로 검증하고 계산하므로 같은 타입을 씁니다.
 * 금액과 환율은 요청에 받은 값 그대로이며, 통화의 최소 단위로 바꾸는 일은 [com.ject.module.expense.implement.ExpenseCalculator]가 합니다.
 * [amount]는 상품 할인과 전체 할인을 모두 적용한 뒤 실제로 낸 결제 총금액입니다. 할인 전 총액은 입력으로 받지 않고 같은 계산기가 구합니다.
 *
 * 전체 1/N([SplitType.EQUAL])이면 [tripMemberIds]만, 품목별([SplitType.ITEM])이면 [items]만 값이 있어야 합니다. 전체 1/N은 [discountAmount]도 0이어야 합니다.
 */
data class CreateExpenseCommand(
    val name: String,
    val splitType: SplitType,
    val currency: ExpenseCurrency,
    val paidDate: LocalDate,
    val paymentMethod: PaymentMethod,
    val payerTripMemberId: Long,
    val amount: BigDecimal,
    val discountAmount: BigDecimal,
    val exchangeRate: BigDecimal,
    val exchangeRateSource: RateSource,
    val exchangeRateProvider: String?,
    val exchangeRateBaseDate: LocalDate?,
    val tripMemberIds: List<Long>?,
    val items: List<Item>?,
) {
    data class Item(
        val name: String?,
        val amount: BigDecimal,
        val discountAmount: BigDecimal,
        val tripMemberIds: List<Long>,
        val originalName: String? = null,
    )
}
