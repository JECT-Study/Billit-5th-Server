package com.ject.module.expense.presentation.request

import com.fasterxml.jackson.annotation.JsonFormat
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.fasterxml.jackson.annotation.OptBoolean
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.expense.domain.RateSource
import com.ject.module.expense.presentation.ExpenseSplitType
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.LocalDate

/**
 * 지출 임시저장본 생성과 수정이 함께 쓰는 요청 본문입니다. 명세의 `ExpenseDraftInput`입니다. 수정도 생략한 필드를 기존 값으로 두지 않고 입력 전체를 다시 받습니다.
 *
 * [name]을 뺀 모든 필드는 생략하거나 `null`로 보낼 수 있으며 둘 다 입력하지 않은 값입니다. [splitType]을 입력하지 않으면 `EQUAL`입니다.
 * 필드마다 형식과 범위만 검사하고 필드 사이 조건은 지출을 등록할 때 검증합니다. 참여자 ID는 문자열로 받아 Controller가 양의 정수인지 확인해 숫자로 바꿉니다.
 * 목록 안의 `null`은 받지 않습니다. 날짜의 빈 문자열과 공백은 Jackson이 `null`로 바꾸지 않도록 엄격하게 읽어 400으로 거절합니다.
 */
data class SaveExpenseDraftRequest(
    @field:NotBlank
    @field:Size(max = NAME_MAX_LENGTH)
    val name: String,
    val splitType: ExpenseSplitType? = null,
    val currency: ExpenseCurrency? = null,
    @param:JsonFormat(lenient = OptBoolean.FALSE)
    val paidDate: LocalDate? = null,
    val paymentMethod: PaymentMethod? = null,
    val payerTripMemberId: String? = null,
    @field:Pattern(regexp = AMOUNT_PATTERN)
    val amount: String? = null,
    @field:Pattern(regexp = AMOUNT_PATTERN)
    val discountAmount: String? = null,
    @field:Pattern(regexp = AMOUNT_PATTERN)
    val exchangeRate: String? = null,
    val exchangeRateSource: RateSource? = null,
    @field:Pattern(regexp = NOT_BLANK_PATTERN)
    @field:Size(max = EXCHANGE_RATE_PROVIDER_MAX_LENGTH)
    val exchangeRateProvider: String? = null,
    @param:JsonFormat(lenient = OptBoolean.FALSE)
    val exchangeRateBaseDate: LocalDate? = null,
    @param:JsonSetter(contentNulls = Nulls.FAIL)
    @field:Size(max = TRIP_MEMBER_IDS_MAX_SIZE)
    val tripMemberIds: List<String>? = null,
    @param:JsonSetter(contentNulls = Nulls.FAIL)
    @field:Valid
    val items: List<Item>? = null,
) {
    /** 명세의 `ExpenseDraftItemInput`입니다. 모든 필드를 생략하거나 `null`로 보낼 수 있습니다. */
    data class Item(
        @field:Pattern(regexp = NOT_BLANK_PATTERN)
        @field:Size(max = ITEM_NAME_MAX_LENGTH)
        val name: String? = null,
        @field:Pattern(regexp = NOT_BLANK_PATTERN)
        @field:Size(max = ITEM_ORIGINAL_NAME_MAX_LENGTH)
        val originalName: String? = null,
        @field:Pattern(regexp = AMOUNT_PATTERN)
        val amount: String? = null,
        @field:Pattern(regexp = AMOUNT_PATTERN)
        val discountAmount: String? = null,
        @param:JsonSetter(contentNulls = Nulls.FAIL)
        @field:Size(max = TRIP_MEMBER_IDS_MAX_SIZE)
        val tripMemberIds: List<String>? = null,
    )

    companion object {
        /** 0 이상이고 정수부가 10자리 이하인 소수점 이하 2자리 문자열입니다. `expense_draft`의 금액 컬럼 `DECIMAL(12,2)`에 들어가는 범위입니다. */
        private const val AMOUNT_PATTERN = "(0|[1-9][0-9]{0,9})\\.[0-9]{2}"

        /** 공백이 아닌 문자를 하나 이상 포함합니다. 값이 없으면 검사하지 않습니다. */
        private const val NOT_BLANK_PATTERN = "(?s).*\\S.*"

        /** 지출명의 최대 길이입니다. DB 컬럼(`expense_draft.name`)은 50자까지 받습니다. */
        private const val NAME_MAX_LENGTH = 20

        /** 지출 품목 이름의 최대 길이입니다. */
        private const val ITEM_NAME_MAX_LENGTH = 50

        /** 지출 품목 원문 이름의 최대 길이입니다. */
        private const val ITEM_ORIGINAL_NAME_MAX_LENGTH = 100

        /** `expense_draft.exchange_rate_provider`의 최대 길이입니다. */
        private const val EXCHANGE_RATE_PROVIDER_MAX_LENGTH = 50

        /** 여행 총인원의 상한입니다. 부담자는 이보다 많을 수 없습니다. */
        private const val TRIP_MEMBER_IDS_MAX_SIZE = 10
    }
}
