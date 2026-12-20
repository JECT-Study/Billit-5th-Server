package com.ject.module.settlement.presentation.request

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls

/** 명세의 `PreparationInput`입니다. 정산할 지출의 ID를 하나씩 보냅니다. 비어 있는지는 Controller가 확인하고, `null`과 목록 안의 `null`은 받지 않습니다. */
data class StartSettlementPreparationRequest(
    @param:JsonSetter(nulls = Nulls.FAIL, contentNulls = Nulls.FAIL)
    val expenseIds: List<String>,
)
