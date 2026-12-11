package com.ject.module.notification.presentation

import com.ject.module.notification.usecase.CheckPushReceiptsUseCase
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 발송한 푸시의 영수증을 확인합니다. 실행 주기는 `app.notification.push-receipt-cron`에서 정합니다. */
@Component
class PushReceiptScheduler(
    private val checkPushReceiptsUseCase: CheckPushReceiptsUseCase,
) {
    @Scheduled(cron = "\${app.notification.push-receipt-cron}", zone = "Asia/Seoul")
    fun check() {
        checkPushReceiptsUseCase.check()
    }
}
