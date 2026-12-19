package com.ject.module.notification.infra.client

import com.ject.external.expo.ExpoPushClient
import com.ject.external.expo.ExpoPushException
import com.ject.external.expo.ExpoPushMessage
import com.ject.module.notification.usecase.port.PushMessage
import com.ject.module.notification.usecase.port.PushReceiptResult
import com.ject.module.notification.usecase.port.PushSendPort
import com.ject.module.notification.usecase.port.PushTicketResult
import io.github.oshai.kotlinlogging.KotlinLogging
import java.time.Duration

/**
 * Expo Push Service로 푸시를 보냅니다.
 *
 * - Expo의 요청당 상한에 맞춰 발송은 100건, 영수증 조회는 1,000건씩 나눠 요청합니다.
 * - 발송의 `429`, `5xx`, 연결 실패와 타임아웃은 [retryDelays]만큼 기다렸다가 다시 보냅니다. 끝내 실패하거나 그 밖의 오류이면 그 묶음을 건너뛰고 오류 로그를 남깁니다.
 * - 영수증 조회는 스케줄러 스레드를 붙잡지 않도록 다시 보내지 않습니다. 받지 못한 영수증은 다음 확인에서 다시 요청합니다.
 * - 기다리는 중 스레드가 중단되면 중단 상태를 되살리고 그 묶음을 건너뜁니다.
 * - 토큰과 문구는 로그에 남기지 않습니다.
 */
class ExpoPushSendAdapter(
    private val expoPushClient: ExpoPushClient,
    private val retryDelays: List<Duration>,
) : PushSendPort {
    override fun send(messages: List<PushMessage>): List<PushTicketResult> =
        messages.chunked(SEND_CHUNK_SIZE).flatMap { chunk ->
            val tickets =
                withRetry("send", chunk.size, retryDelays) {
                    expoPushClient.send(chunk.map { ExpoPushMessage(to = it.pushToken, body = it.body, data = it.data) })
                } ?: return@flatMap emptyList()
            chunk.zip(tickets) { message, ticket ->
                PushTicketResult(
                    pushToken = message.pushToken,
                    ticketId = ticket.id,
                    error = ticket.error,
                    isDeviceNotRegistered = ticket.error == DEVICE_NOT_REGISTERED,
                    message = ticket.message,
                )
            }
        }

    override fun getReceipts(ticketIds: List<String>): Map<String, PushReceiptResult> =
        ticketIds
            .chunked(RECEIPT_CHUNK_SIZE)
            .flatMap { chunk -> withRetry("get_receipts", chunk.size, emptyList()) { expoPushClient.getReceipts(chunk) }.orEmpty().entries }
            .associate { (id, receipt) -> id to PushReceiptResult(receipt.error, receipt.error == DEVICE_NOT_REGISTERED, receipt.message) }

    private fun <T> withRetry(
        operation: String,
        count: Int,
        delays: List<Duration>,
        request: () -> T,
    ): T? {
        var attempt = 0
        while (true) {
            try {
                return request()
            } catch (exception: ExpoPushException) {
                val delay = delays.getOrNull(attempt)
                if (!exception.isRetryable || delay == null) {
                    log.error {
                        "event=expo_push_failed operation=$operation reason=${exception.reason} status=${exception.statusCode} " +
                            "code=${exception.errorCode} count=$count attempts=${attempt + 1}"
                    }
                    return null
                }
                try {
                    Thread.sleep(delay)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    log.error { "event=expo_push_failed operation=$operation reason=INTERRUPTED count=$count attempts=${attempt + 1}" }
                    return null
                }
                attempt++
            }
        }
    }

    companion object {
        private val log = KotlinLogging.logger {}
        private const val SEND_CHUNK_SIZE = 100
        private const val RECEIPT_CHUNK_SIZE = 1_000
        private const val DEVICE_NOT_REGISTERED = "DeviceNotRegistered"
    }
}
