package com.ject.module.exchangerate.domain

import com.ject.global.error.ErrorCode

enum class ExchangeRateErrorCode(
    override val status: Int,
    override val message: String,
) : ErrorCode {
    NOT_PUBLISHED(404, "선택한 날짜 전후에 고시된 환율이 없습니다. 환율을 직접 입력해 주세요."),
    DUPLICATED(409, "같은 통화, 환전 날짜, 환전 수단과 환율의 기록을 이미 등록했습니다."),
    ;

    override val code: String = "EXCHANGE_RATE_$name"
}
