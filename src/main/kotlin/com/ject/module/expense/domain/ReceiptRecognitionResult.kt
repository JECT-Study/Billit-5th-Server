package com.ject.module.expense.domain

import java.math.BigDecimal
import java.time.LocalDate

/**
 * 영수증 한 장에서 읽은 지출 입력값입니다. 인식 엔진과 관계없이 같은 모델이며, 읽지 못한 값은 `null`, 읽은 품목이 없으면 [items]는 비어 있습니다.
 *
 * 금액은 결제 통화 단위 값이고 범위와 자릿수는 확인하기 전입니다. [amount]는 할인을 모두 적용한 뒤 실제로 낸 결제 총금액으로 세금과 봉사료를 포함하며,
 * 지출 입력의 결제 총금액에 그대로 넣을 수 있습니다. 할인 전 총액은 읽지 않습니다. 카드번호, 카드 승인번호, 영수증 번호, 카드사, 가맹점 사업자번호, 주소와 전화번호는
 * 담을 필드가 없으므로 엔진이 읽어도 앱에 전달되지 않습니다.
 */
data class ReceiptRecognitionResult(
    val name: String?,
    val paidDate: LocalDate?,
    val currency: ExpenseCurrency?,
    val amount: BigDecimal?,
    val discountAmount: BigDecimal?,
    val items: List<Item>,
) {
    /** [name]은 한국어로 옮긴 품목명, [originalName]은 영수증에 적힌 품목명입니다. [amount]는 상품 할인 전 품목 금액, [discountAmount]는 그 품목의 상품 할인액입니다. */
    data class Item(
        val name: String?,
        val originalName: String?,
        val amount: BigDecimal?,
        val discountAmount: BigDecimal?,
    )
}
