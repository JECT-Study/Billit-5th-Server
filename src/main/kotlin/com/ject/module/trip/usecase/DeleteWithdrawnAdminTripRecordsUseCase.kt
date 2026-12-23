package com.ject.module.trip.usecase

import com.ject.module.exchangerate.domain.ManualExchangeRateRepository
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.notification.domain.NotificationRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Period
import java.time.ZoneId

/**
 * 관리자가 탈퇴해 삭제된 여행에서 보관 기간이 끝난 기록을 지웁니다.
 *
 * - 한국 시간 기준 관리자의 탈퇴일로부터 90일이 지난 여행에서 지출의 품목, 부담액과 지출 행, 개인 환율 기록을 지웁니다.
 * - 지출 등록 알림이 지출을 참조하므로 지출을 지우는 트랜잭션에서 그 지출의 알림을 먼저 지웁니다.
 * - 정산의 포함 지출(`settlement_expense`)이 참조하는 지출은 남은 정산의 정산서 조회와 수령 확인에 필요해 지우지 않습니다.
 * - 탈퇴 회원의 정산 기록 삭제 배치가 포함 지출 행을 지운 뒤에 부르면, 그 행이 참조하던 지출도 같은 실행에서 지웁니다.
 */
@Service
class DeleteWithdrawnAdminTripRecordsUseCase(
    private val expenseRepository: ExpenseRepository,
    private val manualExchangeRateRepository: ManualExchangeRateRepository,
    private val notificationRepository: NotificationRepository,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    /** 지출마다 한 트랜잭션에서 지웁니다. 한 지출이 실패해도 WARN 로그를 남기고 다음 지출을 처리하며, 실패한 지출은 다음 실행에서 다시 찾습니다. */
    fun delete() {
        val cutoff =
            clock
                .instant()
                .atZone(ZoneId.of("Asia/Seoul"))
                .minus(RETENTION)
                .toInstant()
        var failedCount = 0
        val expenseIds = expenseRepository.findExpiredWithdrawnAdminTripExpenseIds(cutoff)
        expenseIds.forEach { expenseId ->
            runCatching {
                transactionTemplate.executeWithoutResult {
                    notificationRepository.deleteByExpenseId(expenseId)
                    expenseRepository.deleteExpensePermanently(expenseId)
                }
            }.onFailure {
                failedCount++
                log.warn(it) { "event=withdrawn_admin_trip_expense_delete_failed expenseId=$expenseId" }
            }
        }
        val exchangeRateCount = transactionTemplate.execute { manualExchangeRateRepository.deleteExpiredWithdrawnAdminTripRecords(cutoff) }
        log.info {
            "event=withdrawn_admin_trip_records_deleted expenseCount=${expenseIds.size} exchangeRateCount=$exchangeRateCount " +
                "failedCount=$failedCount cutoff=$cutoff"
        }
    }

    companion object {
        val RETENTION: Period = Period.ofDays(90)
        private val log = KotlinLogging.logger {}
    }
}
