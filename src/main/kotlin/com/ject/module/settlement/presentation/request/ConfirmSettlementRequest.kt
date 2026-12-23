package com.ject.module.settlement.presentation.request

import com.ject.module.settlement.presentation.SettlementMethodType

/** 명세의 `MethodInput`입니다. 마지막 미리보기에서 확인한 정산 방식을 받습니다. */
data class ConfirmSettlementRequest(
    val settlementMethod: SettlementMethodType,
)
