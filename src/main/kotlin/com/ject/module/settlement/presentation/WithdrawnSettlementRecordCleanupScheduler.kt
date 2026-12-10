package com.ject.module.settlement.presentation

import com.ject.module.settlement.usecase.DeleteWithdrawnSettlementRecordsUseCase
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 매일 보관 기간이 끝난 탈퇴 회원의 정산 기록을 지웁니다. 실행 주기는 `app.settlement.withdrawn-records.cleanup-cron`에서 정합니다. */
@Component
class WithdrawnSettlementRecordCleanupScheduler(
    private val deleteWithdrawnSettlementRecordsUseCase: DeleteWithdrawnSettlementRecordsUseCase,
) {
    @Scheduled(cron = "\${app.settlement.withdrawn-records.cleanup-cron}", zone = "Asia/Seoul")
    fun deleteExpired() {
        deleteWithdrawnSettlementRecordsUseCase.delete()
    }
}
