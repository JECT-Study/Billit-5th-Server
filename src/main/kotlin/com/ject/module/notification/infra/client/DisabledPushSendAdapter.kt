package com.ject.module.notification.infra.client

import com.ject.module.notification.usecase.port.PushMessage
import com.ject.module.notification.usecase.port.PushReceiptResult
import com.ject.module.notification.usecase.port.PushSendPort
import com.ject.module.notification.usecase.port.PushTicketResult

/** 푸시 발송을 끈 환경에서 씁니다. 아무것도 보내지 않으므로 알림은 알림함에만 남습니다. */
class DisabledPushSendAdapter : PushSendPort {
    override fun send(messages: List<PushMessage>): List<PushTicketResult> = emptyList()

    override fun getReceipts(ticketIds: List<String>): Map<String, PushReceiptResult> = emptyMap()
}
