package com.ject.module.settlement.usecase

import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.WithdrawnSettlementRecordResult
import com.ject.module.settlement.implement.SettlementCompleter
import com.ject.module.trip.domain.TripRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.Period
import java.time.ZoneId

/**
 * 보관 기간이 끝난 탈퇴 회원의 정산 기록을 지웁니다.
 *
 * - 탈퇴 뒤 완료(`COMPLETED`)되거나 취소(`CANCELED`)된 정산은 모든 탈퇴 회원의 송금 관계, 부담액과 정산 결과를 지웁니다.
 * - 정산중(`IN_PROGRESS`) 정산은 한국 시간 기준 탈퇴일로부터 90일이 지난 탈퇴 회원의 같은 기록만 지웁니다. 탈퇴 회원마다 자기 탈퇴 시각으로 판단합니다.
 * - 탈퇴 회원이 결제한 포함 지출과 그 지출의 부담액은 정산 상태와 관계없이 탈퇴일로부터 90일이 지난 뒤에 지웁니다.
 * - 정산중 정산은 지운 뒤 수령 확인과 같은 기준으로 완료를 다시 판단하고, 완료되면 남은 탈퇴 회원의 송금 관계, 부담액과 정산 결과도 지웁니다([SettlementCompleter]).
 * - 정산 총액과 남은 참여자의 정산 결과는 지우지 않습니다. `DRAFT`는 보지 않습니다.
 */
@Service
class DeleteWithdrawnSettlementRecordsUseCase(
    private val settlementRepository: SettlementRepository,
    private val tripRepository: TripRepository,
    private val settlementCompleter: SettlementCompleter,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    /** 정산마다 한 트랜잭션에서 정산 행을 잠그고 잠근 뒤의 상태로 지울 기록을 다시 정합니다. 한 정산이 실패해도 WARN 로그를 남기고 다음 정산을 처리합니다. */
    fun delete() {
        val now = clock.instant()
        val cutoff = now.atZone(ZoneId.of("Asia/Seoul")).minus(RETENTION).toInstant()
        var deletedCount = 0
        var failedCount = 0
        settlementRepository.findWithdrawnMemberRecords(cutoff).groupBy { it.settlementId }.forEach { (settlementId, records) ->
            try {
                if (transactionTemplate.execute { deleteRecords(settlementId, records, cutoff, now) } == true) {
                    deletedCount++
                }
            } catch (exception: Exception) {
                failedCount++
                log.warn(exception) { "event=withdrawn_settlement_records_delete_failed settlementId=$settlementId" }
            }
        }
        log.info { "event=withdrawn_settlement_records_deleted settlementCount=$deletedCount failedCount=$failedCount cutoff=$cutoff" }
    }

    private fun deleteRecords(
        settlementId: Long,
        records: List<WithdrawnSettlementRecordResult>,
        cutoff: Instant,
        now: Instant,
    ): Boolean {
        val settlement = settlementRepository.findSettlementForUpdate(settlementId) ?: return false
        if (settlement.isDeleted() || settlement.status == SettlementStatus.DRAFT) {
            return false
        }
        val expiredIds = records.filter { it.withdrawnAt?.isAfter(cutoff) == false }.map { it.tripMemberId }
        val deletableIds = if (settlement.status == SettlementStatus.IN_PROGRESS) expiredIds else records.map { it.tripMemberId }
        if (deletableIds.isEmpty()) {
            return false
        }
        settlementRepository.deleteWithdrawnMemberRecords(settlementId, deletableIds, now)
        if (expiredIds.isNotEmpty()) {
            settlementRepository.deleteWithdrawnPayerExpenses(settlementId, expiredIds, now)
        }
        if (settlement.status == SettlementStatus.IN_PROGRESS) {
            settlementCompleter.completeIfSettled(settlementId, tripRepository.findParticipants(settlement.tripId), now)
        }
        return true
    }

    companion object {
        val RETENTION: Period = Period.ofDays(90)
        private val log = KotlinLogging.logger {}
    }
}
