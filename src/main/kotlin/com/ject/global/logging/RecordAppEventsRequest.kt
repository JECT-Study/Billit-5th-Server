package com.ject.global.logging

import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.Instant

data class RecordAppEventsRequest(
    @field:Size(min = 1, max = MAX_EVENTS, message = "이벤트는 1개 이상 50개 이하여야 합니다.")
    @field:Valid
    val events: List<AppEventRequest>,
) {
    companion object {
        private const val MAX_EVENTS = 50
    }
}

/**
 * [screen]은 `/trips/[tripId]`처럼 실제 ID를 뺀 화면 경로이고, [name]은 앱을 빌드할 때 정해진 버튼 이름이나 오류 종류입니다.
 * 두 값에는 사용자가 입력한 내용을 넣지 않습니다.
 */
data class AppEventRequest(
    val type: AppEventType,
    @field:Pattern(regexp = SCREEN_PATTERN, message = "화면 경로 형식이 아닙니다.")
    val screen: String,
    @field:Size(min = 1, max = NAME_MAX_LENGTH, message = "이름은 1자 이상 100자 이하여야 합니다.")
    @field:Pattern(regexp = "[^\\p{Cntrl}]*", message = "이름에 제어 문자를 넣을 수 없습니다.")
    val name: String?,
    val occurredAt: Instant,
    @field:Min(0, message = "0 이상이어야 합니다.")
    @field:Max(MAX_ELAPSED_MS, message = "하루를 넘을 수 없습니다.")
    val elapsedMs: Long,
) {
    companion object {
        private const val SCREEN_PATTERN = "/[A-Za-z0-9_./\\[\\]-]{0,99}"
        private const val NAME_MAX_LENGTH = 100
        private const val MAX_ELAPSED_MS = 86_400_000L
    }
}

/** 화면을 떠남, 버튼을 누름, 앱 안에서 오류가 남입니다. */
enum class AppEventType {
    SCREEN,
    TAP,
    ERROR,
}
