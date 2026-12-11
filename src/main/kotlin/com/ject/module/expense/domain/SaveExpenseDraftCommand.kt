package com.ject.module.expense.domain

import java.math.BigDecimal
import java.time.LocalDate

/**
 * 지출 임시저장본 생성과 수정이 함께 쓰는 입력값입니다. 명세의 `ExpenseDraftInput`이며, 수정도 생략한 필드를 기존 값으로 두지 않고 이 값 전체로 바꿉니다.
 *
 * 입력하지 않은 단일 값은 `null`, 배열은 빈 목록입니다. 필드 사이 조건과 참여자의 소속은 지출을 저장할 때 검증하므로 여기서는 확인하지 않습니다.
 * [tripMemberIds]와 [items]는 요청에서 받은 순서를 유지합니다.
 */
data class SaveExpenseDraftCommand(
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
)
