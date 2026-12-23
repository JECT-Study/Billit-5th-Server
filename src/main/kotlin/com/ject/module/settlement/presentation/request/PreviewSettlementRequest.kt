package com.ject.module.settlement.presentation.request

import com.ject.module.settlement.presentation.SettlementMethodType

/** 명세의 `MethodInput`입니다. */
data class PreviewSettlementRequest(
    val settlementMethod: SettlementMethodType,
)
