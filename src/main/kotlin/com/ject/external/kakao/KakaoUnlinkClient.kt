package com.ject.external.kakao

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import io.micrometer.observation.ObservationRegistry
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import java.net.http.HttpClient
import java.time.Duration

/**
 * 카카오 연결 끊기 API(`/v1/user/unlink`)를 어드민 키로 호출합니다.
 *
 * - 연결 2초, 응답 3초로 제한하고 재시도하지 않습니다.
 * - 이미 연결이 끊긴 회원(오류 코드 `-101`)이면 성공으로 끝냅니다.
 * - 실패는 [KakaoUnlinkException]으로 던지며, 어드민 키는 예외에 담지 않습니다.
 */
class KakaoUnlinkClient(
    private val adminKey: String,
    private val unlinkUri: String,
    observationRegistry: ObservationRegistry = ObservationRegistry.NOOP,
) {
    private val restClient =
        RestClient
            .builder()
            .observationRegistry(observationRegistry)
            .requestFactory(
                JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build()).apply {
                    setReadTimeout(READ_TIMEOUT)
                },
            ).build()

    /** [kakaoUserId]는 카카오 회원번호이며, 카카오 ID 토큰의 `sub`와 같습니다. */
    fun unlink(kakaoUserId: String) {
        val form =
            LinkedMultiValueMap<String, String>().apply {
                add("target_id_type", "user_id")
                add("target_id", kakaoUserId)
            }
        try {
            restClient
                .post()
                .uri(unlinkUri)
                .header("Authorization", "KakaoAK $adminKey")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON)
                .body(form)
                .retrieve()
                .toBodilessEntity()
        } catch (exception: HttpClientErrorException) {
            val errorCode = errorCode(exception)
            if (errorCode == NOT_REGISTERED_USER) return
            throw KakaoUnlinkException(exception.statusCode.value(), exception, errorCode)
        } catch (exception: RestClientException) {
            throw KakaoUnlinkException(null, exception)
        }
    }

    private fun errorCode(exception: HttpClientErrorException): Int? =
        try {
            exception.getResponseBodyAs(KakaoErrorResponse::class.java)?.code
        } catch (_: RuntimeException) {
            null
        }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class KakaoErrorResponse(
        @param:JsonProperty("code") val code: Int?,
    )

    companion object {
        /** 앱에 연결되지 않은 사용자입니다. 이미 연결이 끊긴 회원이면 연결 끊기 API도 400과 이 코드로 응답합니다. */
        private const val NOT_REGISTERED_USER = -101
        private val CONNECT_TIMEOUT = Duration.ofSeconds(2)
        private val READ_TIMEOUT = Duration.ofSeconds(3)
    }
}

/** [statusCode]는 카카오가 4xx로 거절했을 때의 HTTP 상태입니다. 장애나 타임아웃이면 `null`입니다. */
class KakaoUnlinkException(
    val statusCode: Int?,
    cause: Throwable,
    /** 카카오 오류 응답의 `code` 값입니다. 읽을 수 없으면 `null`입니다. */
    val errorCode: Int? = null,
) : RuntimeException("카카오 연결 끊기 API 호출에 실패했습니다: status=$statusCode", cause)
