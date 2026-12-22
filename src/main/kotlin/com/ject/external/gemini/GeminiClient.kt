package com.ject.external.gemini

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import io.github.oshai.kotlinlogging.KotlinLogging
import io.micrometer.observation.ObservationRegistry
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.core.JacksonException
import tools.jackson.databind.json.JsonMapper
import java.net.SocketTimeoutException
import java.net.http.HttpClient
import java.net.http.HttpTimeoutException
import java.util.Base64

/**
 * Gemini API의 `models/{model}:generateContent`로 이미지 한 장과 지시문을 보내 JSON 스키마에 맞춘 응답을 받습니다.
 *
 * - API 키는 `x-goog-api-key` 헤더로, 이미지는 base64 inline data로 보냅니다. 응답 형식은 `generationConfig.responseFormat.text`에 JSON 스키마로 지정합니다.
 * - 대화 기록을 서버에 남기는 Interactions API 대신 상태를 남기지 않는 `generateContent`를 씁니다. 검색 그라운딩 같은 도구는 쓰지 않습니다.
 * - 연결과 응답 타임아웃은 [GeminiProperties]를 따르며 모델마다 적용합니다.
 * - [GeminiProperties.models]의 앞 모델 호출이 실패하면 다음 모델로 한 번씩 호출하고, 같은 모델은 다시 호출하지 않습니다.
 */
class GeminiClient(
    private val properties: GeminiProperties,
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

    /** 생성을 끝까지 마친 첫 후보의 텍스트(사고 과정 제외)가 JSON이면 반환합니다. 모든 모델이 실패하면 마지막 모델의 [GeminiException]을 던집니다. */
    fun generateJson(
        prompt: String,
        image: ByteArray,
        mediaType: String,
        schema: Map<String, Any>,
    ): String {
        properties.models.dropLast(1).forEach { model ->
            try {
                return timedGenerateJson(model, prompt, image, mediaType, schema)
            } catch (exception: GeminiException) {
                log.warn {
                    "event=gemini_model_fallback model=$model reason=${exception.reason} status=${exception.statusCode} detail=${exception.detail}"
                }
            }
        }
        return timedGenerateJson(properties.models.last(), prompt, image, mediaType, schema)
    }

    private fun timedGenerateJson(
        model: String,
        prompt: String,
        image: ByteArray,
        mediaType: String,
        schema: Map<String, Any>,
    ): String {
        val startedAt = System.nanoTime()
        return generateJson(model, prompt, image, mediaType, schema).also {
            log.info { "event=gemini_request_completed model=$model durationMs=${(System.nanoTime() - startedAt) / 1_000_000}" }
        }
    }

    private fun generateJson(
        model: String,
        prompt: String,
        image: ByteArray,
        mediaType: String,
        schema: Map<String, Any>,
    ): String {
        val body =
            mapOf(
                "contents" to
                    listOf(
                        mapOf(
                            "parts" to
                                listOf(
                                    mapOf(
                                        "inlineData" to mapOf("mimeType" to mediaType, "data" to Base64.getEncoder().encodeToString(image)),
                                    ),
                                    mapOf("text" to prompt),
                                ),
                        ),
                    ),
                "generationConfig" to
                    mapOf("responseFormat" to mapOf("text" to mapOf("mimeType" to "APPLICATION_JSON", "schema" to schema))),
            )
        val response =
            try {
                restClient
                    .post()
                    .uri("/v1beta/models/{model}:generateContent", model)
                    .header("x-goog-api-key", properties.apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(GenerateContentResponse::class.java)
            } catch (exception: ResourceAccessException) {
                val timeout =
                    generateSequence<Throwable>(exception) { it.cause }.any {
                        it is HttpTimeoutException ||
                            it is SocketTimeoutException
                    }
                throw GeminiException(if (timeout) GeminiFailureReason.TIMEOUT else GeminiFailureReason.CONNECTION, cause = exception)
            } catch (exception: RestClientResponseException) {
                throw GeminiException(GeminiFailureReason.HTTP_ERROR, exception.statusCode.value(), exception)
            } catch (exception: RestClientException) {
                throw GeminiException(GeminiFailureReason.INVALID_RESPONSE, cause = exception)
            }

        // 형식이 잘못된 응답도 과금되므로 검증하기 전에 남깁니다.
        response?.usageMetadata?.let {
            log.info {
                "event=gemini_tokens_used model=$model inputTokens=${it.promptTokenCount ?: 0} " +
                    "outputTokens=${it.candidatesTokenCount ?: 0} thoughtTokens=${it.thoughtsTokenCount ?: 0}"
            }
        }

        val candidate = response?.candidates?.firstOrNull()?.takeIf { it.finishReason == FINISH_REASON_STOP }
        val text =
            candidate
                ?.content
                ?.parts
                .orEmpty()
                .filter { it.thought != true }
                .mapNotNull { it.text }
                .joinToString("")
        if (text.isBlank() || !isJson(text)) {
            val stopReason = response?.promptFeedback?.blockReason ?: response?.candidates?.firstOrNull()?.finishReason
            throw GeminiException(GeminiFailureReason.INVALID_RESPONSE, detail = stopReason)
        }
        return text
    }

    private fun isJson(text: String): Boolean =
        try {
            jsonMapper.readTree(text)
            true
        } catch (_: JacksonException) {
            false
        }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class GenerateContentResponse(
        val candidates: List<Candidate>?,
        val promptFeedback: PromptFeedback?,
        val usageMetadata: UsageMetadata?,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class UsageMetadata(
        val promptTokenCount: Int?,
        val candidatesTokenCount: Int?,
        val thoughtsTokenCount: Int?,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class PromptFeedback(
        val blockReason: String?,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Candidate(
        val content: Content?,
        val finishReason: String?,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Content(
        val parts: List<Part>?,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Part(
        val text: String?,
        val thought: Boolean?,
    )

    companion object {
        private val log = KotlinLogging.logger {}
        private val jsonMapper = JsonMapper.builder().build()

        private const val FINISH_REASON_STOP = "STOP"
    }
}
