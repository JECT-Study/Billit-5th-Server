package com.ject.module.settlement.domain

import com.ject.global.error.ErrorCode

enum class SettlementErrorCode(
    override val status: Int,
    override val message: String,
) : ErrorCode {
    EXPENSE_UNAVAILABLE(409, "수정 중이거나 다른 정산에 포함된 지출이 있습니다. 지출을 다시 선택해주세요."),
    ;

    override val code: String = "SETTLEMENT_$name"
}
