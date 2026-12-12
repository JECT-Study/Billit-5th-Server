package com.ject.global.error

/** [errors]는 오류의 원인이 된 요청 필드를 `errors`에 담아 보낼 때만 씁니다. */
class BusinessException(
    val errorCode: ErrorCode,
    cause: Throwable? = null,
    val errors: List<FieldError>? = null,
) : RuntimeException(errorCode.message, cause)
