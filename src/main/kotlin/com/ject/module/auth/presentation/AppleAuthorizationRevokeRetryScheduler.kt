package com.ject.module.auth.presentation

import com.ject.module.auth.usecase.RetryAppleAuthorizationRevokeUseCase
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 매일 탈퇴한 회원의 남은 애플 연결 해제를 다시 요청합니다. 실행 주기는 `app.auth.apple-revoke-retry.cron`에서 정합니다. */
@Component
class AppleAuthorizationRevokeRetryScheduler(
    private val retryAppleAuthorizationRevokeUseCase: RetryAppleAuthorizationRevokeUseCase,
) {
    @Scheduled(cron = "\${app.auth.apple-revoke-retry.cron}", zone = "Asia/Seoul")
    fun retry() {
        retryAppleAuthorizationRevokeUseCase.retry()
    }
}
