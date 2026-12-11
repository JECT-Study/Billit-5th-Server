package com.ject.module.notification.presentation

import com.ject.module.auth.domain.AuthTokenClaims
import com.ject.module.notification.presentation.request.RegisterPushTokenRequest
import com.ject.module.notification.usecase.RegisterPushTokenUseCase
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** 푸시 토큰 API입니다. 토큰은 요청한 Access Token의 로그인 세션에 연결합니다. */
@RestController
@RequestMapping("/api/v1/me")
class PushDeviceController(
    private val registerPushTokenUseCase: RegisterPushTokenUseCase,
) {
    @PutMapping("/push-token")
    fun registerPushToken(
        @AuthenticationPrincipal accessToken: Jwt,
        @Valid @RequestBody request: RegisterPushTokenRequest,
    ): ResponseEntity<Void> {
        registerPushTokenUseCase.register(
            memberId = checkNotNull(accessToken.subject).toLong(),
            authSessionId = UUID.fromString(checkNotNull(accessToken.getClaimAsString(AuthTokenClaims.SESSION_ID))),
            pushToken = request.pushToken,
        )

        return ResponseEntity.noContent().build()
    }
}
