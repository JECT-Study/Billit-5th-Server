package com.ject.external.expo

/** Expo Push Service 요청 전체의 실패입니다. 메시지별 오류는 [ExpoPushTicket]과 [ExpoPushReceipt]로 받습니다. 토큰과 본문은 담지 않습니다. */
class ExpoPushException(
    val reason: ExpoPushFailureReason,
    val statusCode: Int? = null,
    cause: Throwable? = null,
    /** Expo 오류 응답의 첫 `code` 값입니다. 읽을 수 없으면 `null`입니다. */
    val errorCode: String? = null,
) : RuntimeException("Expo Push Service 호출에 실패했습니다: $reason", cause) {
    /** `429`, `5xx`, 연결 실패와 타임아웃은 잠시 뒤 다시 보내면 성공할 수 있습니다. */
    val isRetryable: Boolean
        get() =
            when (reason) {
                ExpoPushFailureReason.CONNECTION, ExpoPushFailureReason.TIMEOUT -> true
                ExpoPushFailureReason.HTTP_ERROR -> statusCode == TOO_MANY_REQUESTS || (statusCode != null && statusCode >= SERVER_ERROR)
                ExpoPushFailureReason.INVALID_RESPONSE -> false
            }

    companion object {
        private const val TOO_MANY_REQUESTS = 429
        private const val SERVER_ERROR = 500
    }
}

enum class ExpoPushFailureReason {
    /** 연결하지 못했습니다. */
    CONNECTION,

    /** 응답 타임아웃입니다. */
    TIMEOUT,

    /** 4xx나 5xx로 응답했습니다. [ExpoPushException.statusCode]를 함께 줍니다. */
    HTTP_ERROR,

    /** 응답 본문을 읽을 수 없거나 요청과 개수가 맞지 않습니다. */
    INVALID_RESPONSE,
}
