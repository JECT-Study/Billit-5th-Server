package com.ject.external.expo

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import io.micrometer.observation.ObservationRegistry
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import java.net.SocketTimeoutException
import java.net.http.HttpClient
import java.net.http.HttpTimeoutException

/** Expo 푸시 메시지 하나입니다. [data]는 앱이 알림을 눌렀을 때 화면을 고르는 값입니다. */
data class ExpoPushMessage(
    val to: String,
    val body: String,
    val data: Map<String, String>,
)

/** 메시지 하나의 발송 접수 결과입니다. 접수되면 [id]가 있고, 아니면 [error]에 Expo의 오류 코드가, [message]에 푸시 토큰을 가린 실패 설명이 있습니다. */
data class ExpoPushTicket(
    val id: String?,
    val error: String?,
    val message: String? = null,
)

/** 접수한 메시지의 전달 결과입니다. 실패하면 [error]에 Expo의 오류 코드가, [message]에 푸시 토큰을 가린 실패 설명이 있습니다. */
data class ExpoPushReceipt(
    val error: String?,
    val message: String? = null,
)

/**
 * Expo Push Service로 푸시를 보내고 전달 결과(영수증)를 조회합니다.
 *
 * - 접근 토큰이 있으면 `Authorization: Bearer`로 보냅니다.
 * - 요청 한 번의 메시지 수와 영수증 ID 수 제한, 재시도는 호출하는 쪽이 정합니다. 이 클라이언트는 한 번만 요청합니다.
 * - 요청 전체의 실패는 [ExpoPushException]으로 던집니다.
 */
class ExpoPushClient(
    private val properties: ExpoPushProperties,
    observationRegistry: ObservationRegistry = ObservationRegistry.NOOP,
) {
    private val restClient =
        RestClient
            .builder()
            .observationRegistry(observationRegistry)
            .baseUrl(properties.baseUrl)
            .requestFactory(
                JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(properties.connectTimeout).build()).apply {
                    setReadTimeout(properties.readTimeout)
                },
            ).build()

    /** [messages]를 보내고 같은 순서의 접수 결과를 반환합니다. */
    fun send(messages: List<ExpoPushMessage>): List<ExpoPushTicket> {
        val response = post(SEND_PATH, messages, SendResponse::class.java)
        val tickets = response?.data
        if (tickets == null || tickets.size != messages.size) {
            throw ExpoPushException(ExpoPushFailureReason.INVALID_RESPONSE)
        }
        return tickets.map {
            ExpoPushTicket(
                id = if (it.status == STATUS_OK) it.id else null,
                error = it.details?.error ?: it.errorCode(),
                message = it.maskedMessage(),
            )
        }
    }

    /** [ticketIds]의 영수증을 조회합니다. 아직 결과가 없거나 보관 기간이 지난 티켓은 결과에서 빠집니다. */
    fun getReceipts(ticketIds: List<String>): Map<String, ExpoPushReceipt> {
        val response = post(RECEIPTS_PATH, mapOf("ids" to ticketIds), ReceiptsResponse::class.java)
        val receipts = response?.data ?: throw ExpoPushException(ExpoPushFailureReason.INVALID_RESPONSE)
        return receipts.mapValues { (_, receipt) ->
            ExpoPushReceipt(receipt.details?.error ?: receipt.errorCode(), receipt.maskedMessage())
        }
    }

    private fun <T : Any> post(
        path: String,
        body: Any,
        type: Class<T>,
    ): T? =
        try {
            restClient
                .post()
                .uri(path)
                .headers { headers -> properties.accessToken.takeIf { it.isNotBlank() }?.let { headers.setBearerAuth(it) } }
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(type)
        } catch (exception: ResourceAccessException) {
            val timeout =
                generateSequence<Throwable>(exception) { it.cause }.any {
                    it is HttpTimeoutException ||
                        it is SocketTimeoutException
                }
            throw ExpoPushException(if (timeout) ExpoPushFailureReason.TIMEOUT else ExpoPushFailureReason.CONNECTION, cause = exception)
        } catch (exception: RestClientResponseException) {
            throw ExpoPushException(ExpoPushFailureReason.HTTP_ERROR, exception.statusCode.value(), exception, requestErrorCode(exception))
        } catch (exception: RestClientException) {
            throw ExpoPushException(ExpoPushFailureReason.INVALID_RESPONSE, cause = exception)
        }

    private fun requestErrorCode(exception: RestClientResponseException): String? =
        try {
            exception
                .getResponseBodyAs(ErrorsResponse::class.java)
                ?.errors
                ?.firstOrNull()
                ?.code
        } catch (_: RuntimeException) {
            null
        }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class ErrorsResponse(
        val errors: List<RequestError>?,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class RequestError(
        val code: String?,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class SendResponse(
        val data: List<Result>?,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class ReceiptsResponse(
        val data: Map<String, Result>?,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Result(
        val status: String?,
        val id: String?,
        val message: String?,
        val details: Details?,
    ) {
        /** 오류인데 오류 코드가 없으면 알 수 없는 오류로 봅니다. */
        fun errorCode(): String? = if (status == STATUS_OK) null else UNKNOWN_ERROR

        /** Expo와 기기의 푸시 토큰을 가리고 로그 한 줄에 맞게 줄인 설명입니다. */
        fun maskedMessage(): String? = message?.replace(PUSH_TOKEN, "<token>")?.replace(WHITESPACES, " ")?.take(MAX_MESSAGE_LENGTH)
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Details(
        val error: String?,
    )

    companion object {
        private const val SEND_PATH = "/--/api/v2/push/send"
        private const val RECEIPTS_PATH = "/--/api/v2/push/getReceipts"
        private const val STATUS_OK = "ok"
        private const val UNKNOWN_ERROR = "Unknown"
        private const val MAX_MESSAGE_LENGTH = 300

        /** Expo 토큰과, 공백 없이 길게 이어지는 APNs와 FCM 기기 토큰입니다. */
        private val PUSH_TOKEN = Regex("""Expo(nent)?PushToken\[[^]]*]|[\w:-]{40,}""")
        private val WHITESPACES = Regex("""\s+""")
    }
}
