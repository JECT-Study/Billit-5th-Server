package com.ject.module.notification.presentation

import com.ject.global.pagination.PageResponse
import com.ject.global.response.ApiResponse
import com.ject.module.notification.presentation.request.ListNotificationsRequest
import com.ject.module.notification.presentation.response.NotificationSummaryResponse
import com.ject.module.notification.presentation.response.UnreadNotificationCountResponse
import com.ject.module.notification.usecase.CountUnreadNotificationsUseCase
import com.ject.module.notification.usecase.ListNotificationsUseCase
import com.ject.module.notification.usecase.ReadNotificationsUseCase
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 알림함 목록, 읽음과 안 읽은 알림 개수 API입니다. */
@RestController
@RequestMapping("/api/v1/me/notifications")
class NotificationController(
    private val listNotificationsUseCase: ListNotificationsUseCase,
    private val readNotificationsUseCase: ReadNotificationsUseCase,
    private val countUnreadNotificationsUseCase: CountUnreadNotificationsUseCase,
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
                            tripId = it.tripId?.toString(),
                            settlementId = it.settlementId?.toString(),
                            expenseId = it.expenseId?.toString(),
                            isTripAvailable = it.isTripAvailable,
                            isRead = it.isRead,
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

    @GetMapping("/unread-count")
    fun countUnread(
        @AuthenticationPrincipal accessToken: Jwt,
    ): ApiResponse<UnreadNotificationCountResponse> =
        ApiResponse(UnreadNotificationCountResponse(countUnreadNotificationsUseCase.count(checkNotNull(accessToken.subject).toLong())))

    @PostMapping("/{notificationId}/read")
    fun read(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable notificationId: Long,
    ): ResponseEntity<Void> {
        readNotificationsUseCase.read(checkNotNull(accessToken.subject).toLong(), notificationId)
        return ResponseEntity.noContent().build()
    }

    @PostMapping("/read")
    fun readAll(
        @AuthenticationPrincipal accessToken: Jwt,
    ): ResponseEntity<Void> {
        readNotificationsUseCase.readAll(checkNotNull(accessToken.subject).toLong())
        return ResponseEntity.noContent().build()
    }
}
