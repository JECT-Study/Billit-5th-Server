package com.ject.module.settlement.presentation

/** 명세의 `PreparationInput.selectionMode`입니다. `EXPLICIT`은 지출 ID를 하나씩 고르고, `FILTER`는 필터에 맞는 지출 전체에서 일부를 뺍니다. */
enum class SettlementSelectionMode {
    EXPLICIT,
    FILTER,
}
