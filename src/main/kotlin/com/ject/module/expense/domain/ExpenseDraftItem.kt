package com.ject.module.expense.domain

import com.fasterxml.jackson.annotation.JsonFormat
import com.fasterxml.jackson.annotation.JsonProperty
import java.math.BigDecimal

/**
 * 지출 임시저장본에 회원이 입력한 품목 하나입니다. 입력하지 않은 값은 `null`, 고르지 않은 부담자는 빈 목록입니다.
 *
 * `expense_draft.items` JSONB 배열의 원소로 저장합니다. 키는 `name`, `amount`, `discount_amount`, `trip_member_ids`이고,
 * 금액은 입력값의 소수점 이하 2자리를 유지하도록 문자열로, 부담자는 여행 참여자 ID의 정수 배열로 저장합니다.
 */
data class ExpenseDraftItem(
    @param:JsonProperty("name")
    @get:JsonProperty("name")
    val name: String?,
    @param:JsonProperty("amount")
    @get:JsonProperty("amount")
    @get:JsonFormat(shape = JsonFormat.Shape.STRING)
    val amount: BigDecimal?,
    @param:JsonProperty("discount_amount")
    @get:JsonProperty("discount_amount")
    @get:JsonFormat(shape = JsonFormat.Shape.STRING)
    val discountAmount: BigDecimal?,
    @param:JsonProperty("trip_member_ids")
    @get:JsonProperty("trip_member_ids")
    val tripMemberIds: List<Long>,
)
