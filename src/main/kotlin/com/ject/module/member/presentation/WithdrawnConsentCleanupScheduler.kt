package com.ject.module.member.presentation

import com.ject.module.member.usecase.DeleteExpiredWithdrawnConsentsUseCase
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 매일 탈퇴 후 보관 기간이 지난 약관 동의 기록을 지웁니다. 실행 주기는 `app.member.consent.cleanup-cron`에서 정합니다. */
@Component
class WithdrawnConsentCleanupScheduler(
    private val deleteExpiredWithdrawnConsentsUseCase: DeleteExpiredWithdrawnConsentsUseCase,
) {
    @Scheduled(cron = "\${app.member.consent.cleanup-cron}", zone = "Asia/Seoul")
    fun deleteExpired() {
        deleteExpiredWithdrawnConsentsUseCase.delete()
    }
}
