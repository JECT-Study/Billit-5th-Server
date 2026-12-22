package com.ject.global.logging

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.validation.Valid
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

/**
 * 테스트용 앱의 화면 이동, 버튼과 오류를 서버 로그에 남깁니다. DB에 저장하지 않으며 로그 보관 기간이 지나면 지워집니다.
 *
 * 회원별 이용 기록에 대한 정식 동의 문구가 없으므로 운영에서는 `app.app-events.enabled`를 끕니다.
 */
@RestController
@ConditionalOnBooleanProperty("app.app-events.enabled")
class AppEventController {
    @PostMapping("/api/v1/me/app-events")
    fun record(
        @AuthenticationPrincipal accessToken: Jwt,
        @RequestHeader(HttpHeaders.USER_AGENT, required = false) userAgent: String?,
        @Valid @RequestBody request: RecordAppEventsRequest,
    ): ResponseEntity<Void> {
        request.events.forEach { event ->
            log.atInfo {
                message = "event=app_event type=${event.type} screen=${event.screen}"
                payload =
                    mapOf(
                        "event" to "app_event",
                        "type" to event.type.name,
                        "screen" to event.screen,
                        "name" to event.name,
                        "occurred_at" to event.occurredAt.toString(),
                        "elapsed_ms" to event.elapsedMs,
                        "member_id" to accessToken.subject,
                        "user_agent" to userAgent?.take(USER_AGENT_MAX_LENGTH),
                    ).filterValues { it != null }
            }
        }
        return ResponseEntity.noContent().build()
    }

    companion object {
        private const val USER_AGENT_MAX_LENGTH = 200
        private val log = KotlinLogging.logger {}
    }
}
