package com.ject.module.settlement.presentation

import com.ject.module.expense.usecase.DeleteWithdrawnPayerExpensesUseCase
import com.ject.module.settlement.usecase.DeleteWithdrawnSettlementRecordsUseCase
import com.ject.module.trip.usecase.DeleteWithdrawnAdminTripRecordsUseCase
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 매일 보관 기간이 끝난 탈퇴 회원의 정산 기록, 탈퇴 회원이 결제한 지출과 관리자가 탈퇴한 여행의 기록을 지웁니다. 실행 주기는 `app.settlement.withdrawn-records.cleanup-cron`에서 정합니다.
 *
 * 정산의 포함 지출 행이 지출을 참조하므로 정산 기록을 먼저 지운 뒤 지출을 지웁니다.
 * 관리자가 탈퇴한 여행의 기록은 탈퇴 회원이 결제한 지출을 지운 뒤 남은 지출을 지웁니다.
 */
@Component
class WithdrawnSettlementRecordCleanupScheduler(
    private val deleteWithdrawnSettlementRecordsUseCase: DeleteWithdrawnSettlementRecordsUseCase,
    private val deleteWithdrawnPayerExpensesUseCase: DeleteWithdrawnPayerExpensesUseCase,
    private val deleteWithdrawnAdminTripRecordsUseCase: DeleteWithdrawnAdminTripRecordsUseCase,
) {
    @Scheduled(cron = "\${app.settlement.withdrawn-records.cleanup-cron}", zone = "Asia/Seoul")
    fun deleteExpired() {
        deleteWithdrawnSettlementRecordsUseCase.delete()
        deleteWithdrawnPayerExpensesUseCase.delete()
        deleteWithdrawnAdminTripRecordsUseCase.delete()
    }
}
