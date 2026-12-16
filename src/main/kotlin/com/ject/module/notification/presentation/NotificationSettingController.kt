package com.ject.module.notification.presentation

import com.ject.global.response.ApiResponse
import com.ject.module.notification.presentation.request.UpdateNotificationSettingsRequest
import com.ject.module.notification.presentation.response.NotificationSettingsResponse
import com.ject.module.notification.usecase.GetNotificationSettingsUseCase
import com.ject.module.notification.usecase.UpdateNotificationSettingsUseCase
import jakarta.validation.Valid
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 알림 종류별 푸시 수신 설정 API입니다. */
@RestController
@RequestMapping("/api/v1/me/notification-settings")
class NotificationSettingController(
    private val getNotificationSettingsUseCase: GetNotificationSettingsUseCase,
    private val updateNotificationSettingsUseCase: UpdateNotificationSettingsUseCase,
) {
    @GetMapping
    fun getNotificationSettings(
        @AuthenticationPrincipal accessToken: Jwt,
    ): ApiResponse<NotificationSettingsResponse> {
        val settings = getNotificationSettingsUseCase.get(memberId(accessToken))

        return ApiResponse(NotificationSettingsResponse.from(settings))
    }

    @PatchMapping
    fun updateNotificationSettings(
        @AuthenticationPrincipal accessToken: Jwt,
        @Valid @RequestBody request: UpdateNotificationSettingsRequest,
    ): ApiResponse<NotificationSettingsResponse> {
        val settings =
            updateNotificationSettingsUseCase.update(
                memberId = memberId(accessToken),
                settlementPushEnabled = request.isSettlementPushEnabled,
                receivedPushEnabled = request.isReceivedPushEnabled,
                expensePushEnabled = request.isExpensePushEnabled,
                marketingPushEnabled = request.isMarketingPushEnabled,
                platform = request.platform,
                appVersion = request.appVersion,
            )

        return ApiResponse(NotificationSettingsResponse.from(settings))
    }

    private fun memberId(accessToken: Jwt): Long = checkNotNull(accessToken.subject).toLong()
}
