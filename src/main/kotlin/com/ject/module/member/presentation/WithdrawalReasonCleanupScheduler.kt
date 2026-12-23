package com.ject.module.member.presentation

import com.ject.module.member.usecase.DeleteExpiredWithdrawalReasonsUseCase
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 매일 탈퇴 날짜로부터 보관 기간이 지난 탈퇴 사유를 지웁니다. 실행 주기는 `app.member.withdrawal-reason.cleanup-cron`에서 정합니다. */
@Component
class WithdrawalReasonCleanupScheduler(
    private val deleteExpiredWithdrawalReasonsUseCase: DeleteExpiredWithdrawalReasonsUseCase,
) {
    @Scheduled(cron = "\${app.member.withdrawal-reason.cleanup-cron}", zone = "Asia/Seoul")
    fun deleteExpired() {
        deleteExpiredWithdrawalReasonsUseCase.delete()
    }
}
