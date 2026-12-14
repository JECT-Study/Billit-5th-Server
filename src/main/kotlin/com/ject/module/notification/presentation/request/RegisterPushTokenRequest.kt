package com.ject.module.notification.presentation.request

import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/** 앱이 `expo-notifications`로 받은 Expo 푸시 토큰입니다. `ExponentPushToken[...]` 또는 `ExpoPushToken[...]` 형식만 받습니다. */
data class RegisterPushTokenRequest(
    @field:Size(max = PUSH_TOKEN_MAX_LENGTH, message = PUSH_TOKEN_MESSAGE)
    @field:Pattern(regexp = PUSH_TOKEN_PATTERN, message = PUSH_TOKEN_MESSAGE)
    val pushToken: String,
) {
    companion object {
        private const val PUSH_TOKEN_MAX_LENGTH = 255
        private const val PUSH_TOKEN_PATTERN = "^(ExponentPushToken|ExpoPushToken)\\[[^\\[\\]\\s]+]$"
        private const val PUSH_TOKEN_MESSAGE = "Expo 푸시 토큰 형식이 아닙니다."
    }
}
