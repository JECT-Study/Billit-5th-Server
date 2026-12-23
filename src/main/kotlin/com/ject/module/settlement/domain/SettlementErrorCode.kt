package com.ject.module.settlement.domain

import com.ject.global.error.ErrorCode

enum class SettlementErrorCode(
    override val status: Int,
    override val message: String,
) : ErrorCode {
    EXPENSE_UNAVAILABLE(409, "수정 중이거나 다른 정산에 포함된 지출이 있습니다. 지출을 다시 선택해주세요."),
    PREPARATION_INVALID(409, "정산 준비 시간이 지났거나 취소된 정산입니다. 정산을 다시 시작해주세요."),
    PREVIEW_MISMATCH(409, "정산 미리보기를 다시 확인해주세요."),
    RECEIPT_NOT_ALLOWED(409, "수령을 확인할 수 없는 송금입니다."),
    CANCELLATION_NOT_ALLOWED(409, "취소할 수 없는 정산입니다."),
    ;

    override val code: String = "SETTLEMENT_$name"
}
