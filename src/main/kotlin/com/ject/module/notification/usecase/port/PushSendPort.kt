package com.ject.module.notification.usecase.port

/**
 * 기기로 푸시를 보내고 전달 결과를 확인합니다.
 *
 * 푸시 서비스는 발송 요청을 접수하면 티켓을 돌려주고, 실제 전달 결과는 나중에 영수증으로 알려 줍니다.
 * 요청 전체가 실패하면 구현이 다시 보내거나 오류 로그를 남기며, 예외를 던지지 않습니다.
 */
interface PushSendPort {
    /** [messages]를 보내고 메시지별 티켓을 반환합니다. 요청이 끝내 실패한 메시지는 결과에서 빠집니다. */
    fun send(messages: List<PushMessage>): List<PushTicketResult>

    /** 티켓 [ticketIds]의 영수증을 티켓 ID별로 반환합니다. 아직 결과가 없거나 조회에 실패한 티켓은 빠집니다. */
    fun getReceipts(ticketIds: List<String>): Map<String, PushReceiptResult>
}

/** 기기 하나로 보낼 푸시입니다. [data]는 앱이 알림을 눌렀을 때 열 화면을 고르는 값입니다. */
data class PushMessage(
    val pushToken: String,
    val body: String,
    val data: Map<String, String>,
)

/** [pushToken]으로 보낸 푸시의 접수 결과입니다. 접수되면 [ticketId]가 있고, 아니면 [error]에 푸시 서비스의 오류 코드가, [message]에 푸시 토큰을 가린 실패 설명이 있습니다. */
data class PushTicketResult(
    val pushToken: String,
    val ticketId: String?,
    val error: String?,
    val isDeviceNotRegistered: Boolean,
    val message: String? = null,
)

/** 전달 결과입니다. 실패하면 [error]에 푸시 서비스의 오류 코드가, [message]에 푸시 토큰을 가린 실패 설명이 있습니다. */
data class PushReceiptResult(
    val error: String?,
    val isDeviceNotRegistered: Boolean,
    val message: String? = null,
)
