package com.ject.module.expense.usecase

import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.notification.domain.NotificationRepository
import com.ject.module.trip.domain.TripRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Period
import java.time.ZoneId

/**
 * 보관 기간이 끝난 탈퇴 회원이 결제한 지출을 지웁니다.
 *
 * - 한국 시간 기준 결제자의 탈퇴일로부터 90일이 지난 지출은 품목, 부담액과 지출 행을 지우고, 삭제되지 않았던 지출이면 여행에 `records_deleted_at`을 남깁니다.
 * - 점유한 정산이 완료(`COMPLETED`)된 지출은 품목만 지웁니다.
 * - 지출 등록 알림이 지출을 참조하므로 같은 트랜잭션에서 그 지출의 알림을 먼저 지웁니다.
 * - 정산의 포함 지출 행이 지출을 참조하므로, 같은 보관 기간으로 그 행을 지우는 정산 기록 삭제 배치를 먼저 실행한 뒤에 부릅니다.
 */
@Service
class DeleteWithdrawnPayerExpensesUseCase(
    private val expenseRepository: ExpenseRepository,
    private val tripRepository: TripRepository,
    private val notificationRepository: NotificationRepository,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    /** 지출마다 한 트랜잭션에서 지웁니다. 한 지출이 실패해도 WARN 로그를 남기고 다음 지출을 처리하며, 실패한 지출은 다음 실행에서 다시 찾습니다. */
    fun delete() {
        val now = clock.instant()
        val cutoff = now.atZone(ZoneId.of("Asia/Seoul")).minus(RETENTION).toInstant()
        var failedCount = 0
        val expired = expenseRepository.findExpiredWithdrawnPayerExpenses(cutoff)
        expired.forEach { expense ->
            val expenseId = checkNotNull(expense.id)
            runCatching {
                transactionTemplate.executeWithoutResult {
                    notificationRepository.deleteByExpenseId(expenseId)
                    expenseRepository.deleteExpensePermanently(expenseId)
                    if (!expense.isDeleted()) {
                        tripRepository.recordRecordsDeleted(expense.tripId, now)
                    }
                }
            }.onFailure {
                failedCount++
                log.warn(it) { "event=withdrawn_payer_expense_delete_failed expenseId=$expenseId" }
            }
        }
        val settled = expenseRepository.findSettledWithdrawnPayerExpenseIdsWithItems()
        settled.forEach { expenseId ->
            runCatching { transactionTemplate.executeWithoutResult { expenseRepository.deleteItems(expenseId) } }.onFailure {
                failedCount++
                log.warn(it) { "event=withdrawn_payer_expense_items_delete_failed expenseId=$expenseId" }
            }
        }
        log.info {
            "event=withdrawn_payer_expenses_deleted expenseCount=${expired.size} itemExpenseCount=${settled.size} " +
                "failedCount=$failedCount cutoff=$cutoff"
        }
    }

    companion object {
        val RETENTION: Period = Period.ofDays(90)
        private val log = KotlinLogging.logger {}
    }
}
