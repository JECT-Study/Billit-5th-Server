package com.ject.external.exchangerate

enum class ExchangeRateFailureReason {
    CONNECTION,

    /** 연결 대기(`connect-timeout`) 안에 TCP 연결과 HTTPS 연결 준비를 끝내지 못했습니다. */
    CONNECT_TIMEOUT,

    /** 응답 대기(`read-timeout`) 안에 응답을 받지 못했습니다. 응답 대기는 연결 시간을 포함해 세므로 연결 중에 끝나도 이 이유입니다. */
    READ_TIMEOUT,
    HTTP_ERROR,
    INVALID_RESPONSE,
}
