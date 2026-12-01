package com.ject.module.settlement.presentation.request

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.ject.module.settlement.presentation.SettlementSelectionMode
import java.time.LocalDate

/** 명세의 `PreparationInput`입니다. 선택 방식과 필드의 조합은 Controller가 확인합니다. 생략할 수 있는 필드도 `null`과 목록 안의 `null`은 받지 않습니다. */
data class StartSettlementPreparationRequest(
    val selectionMode: SettlementSelectionMode,
    @param:JsonSetter(nulls = Nulls.FAIL, contentNulls = Nulls.FAIL)
    val expenseIds: List<String>? = null,
    @param:JsonSetter(nulls = Nulls.FAIL)
    val filter: Filter? = null,
    @param:JsonSetter(nulls = Nulls.FAIL, contentNulls = Nulls.FAIL)
    val excludedExpenseIds: List<String>? = null,
) {
    /** 지출 목록과 같은 결제 날짜 필터입니다. 페이지 조건은 받지 않으며, 날짜를 생략하면 그 경계를 두지 않습니다. */
    data class Filter(
        @param:JsonSetter(nulls = Nulls.FAIL)
        val fromDate: LocalDate? = null,
        @param:JsonSetter(nulls = Nulls.FAIL)
        val toDate: LocalDate? = null,
    )
}
