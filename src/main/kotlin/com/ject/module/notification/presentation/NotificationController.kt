package com.ject.module.notification.presentation

import com.ject.global.pagination.PageResponse
import com.ject.module.notification.presentation.request.ListNotificationsRequest
import com.ject.module.notification.presentation.response.NotificationSummaryResponse
import com.ject.module.notification.usecase.ListNotificationsUseCase
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 알림함 API입니다. */
@RestController
@RequestMapping("/api/v1/me/notifications")
class NotificationController(
    private val listNotificationsUseCase: ListNotificationsUseCase,
) {
    @GetMapping
    fun listNotifications(
        @AuthenticationPrincipal accessToken: Jwt,
        @Valid request: ListNotificationsRequest,
    ): ResponseEntity<PageResponse<NotificationSummaryResponse>> {
        val result = listNotificationsUseCase.list(checkNotNull(accessToken.subject).toLong(), request.page, request.size)

        return ResponseEntity.ok(
            PageResponse.from(
                data =
                    result.items.map {
                        NotificationSummaryResponse(
                            notificationId = it.notificationId.toString(),
                            type = it.type,
                            message = it.message,
                            tripId = it.tripId.toString(),
                            settlementId = it.settlementId?.toString(),
                            expenseId = it.expenseId?.toString(),
                            isTripAvailable = it.isTripAvailable,
                            createdAt = it.createdAt,
                        )
                    },
                page = request.page,
                size = request.size,
                totalElements = result.totalElements,
                hasNext = result.hasNext,
            ),
        )
    }
}
