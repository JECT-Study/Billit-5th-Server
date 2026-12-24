package com.ject.module.settlement.infra.persistence

import com.ject.module.settlement.domain.IncompleteTransferCountResult
import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementBalance
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.SettlementTotal
import com.ject.module.settlement.domain.Transfer
import com.ject.module.settlement.domain.WithdrawnSettlementRecordResult
import com.ject.module.settlement.infra.persistence.jpa.SettlementBalanceJpaRepository
import com.ject.module.settlement.infra.persistence.jpa.SettlementExpenseJpaRepository
import com.ject.module.settlement.infra.persistence.jpa.SettlementExpenseShareJpaRepository
import com.ject.module.settlement.infra.persistence.jpa.SettlementJpaRepository
import com.ject.module.settlement.infra.persistence.jpa.SettlementTotalJpaRepository
import com.ject.module.settlement.infra.persistence.jpa.TransferJpaRepository
import com.ject.module.trip.domain.TripMemberStatus
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class SettlementRepositoryAdapter(
    private val settlementJpaRepository: SettlementJpaRepository,
    private val settlementExpenseJpaRepository: SettlementExpenseJpaRepository,
    private val settlementExpenseShareJpaRepository: SettlementExpenseShareJpaRepository,
    private val settlementTotalJpaRepository: SettlementTotalJpaRepository,
    private val settlementBalanceJpaRepository: SettlementBalanceJpaRepository,
    private val transferJpaRepository: TransferJpaRepository,
) : SettlementRepository {
    override fun saveSettlement(settlement: Settlement): Long = checkNotNull(settlementJpaRepository.save(settlement).id)

    override fun findSettlement(settlementId: Long): Settlement? = settlementJpaRepository.findByIdOrNull(settlementId)

    override fun findSettlementForUpdate(settlementId: Long): Settlement? = settlementJpaRepository.findByIdForUpdate(settlementId)

    override fun findExpiredPreparationIds(
        tripId: Long,
        now: Instant,
    ): List<Long> = settlementJpaRepository.findExpiredPreparationIds(tripId, SettlementStatus.DRAFT, now)

    override fun extendPreparationLock(
        settlementId: Long,
        expiresAt: Instant,
    ) {
        settlementJpaRepository.updatePreparationLockExpiresAt(settlementId, expiresAt)
    }

    override fun changeSettlementMethod(
        settlementId: Long,
        settlementMethod: SettlementMethod,
        settlementCurrency: String?,
        now: Instant,
    ) {
        // 호출하는 쪽이 행을 잠그고 확인했으므로 0건이면 확인과 쓰기가 어긋난 것입니다. 예외로 트랜잭션을 롤백합니다.
        val updated =
            settlementJpaRepository.updateSettlementMethod(settlementId, settlementMethod, settlementCurrency, now, SettlementStatus.DRAFT)
        check(updated == 1) { "정산 방식을 바꿀 준비 정산이 없습니다: $settlementId" }
    }

    override fun deletePreparation(
        settlementId: Long,
        now: Instant,
    ) {
        // 호출하는 쪽이 행을 잠그고 확인했으므로 0건이면 확인과 쓰기가 어긋난 것입니다. 예외로 지출 점유 해제까지 롤백합니다.
        check(
            settlementJpaRepository.deletePreparation(settlementId, now, SettlementStatus.DRAFT) == 1,
        ) { "삭제할 준비 정산이 없습니다: $settlementId" }
    }

    override fun saveSettlementExpenses(
        settlementId: Long,
        tripId: Long,
        expenseIds: Collection<Long>,
        now: Instant,
    ) {
        // 넘긴 지출마다 한 행을 넣으므로 수가 다르면 점유나 삭제 상태가 계산할 때와 어긋난 것입니다. 예외로 트랜잭션을 롤백합니다.
        val inserted = settlementExpenseJpaRepository.insertAll(settlementId, tripId, expenseIds.toTypedArray(), now)
        check(inserted == expenseIds.size) { "포함 지출 스냅샷을 모두 저장하지 못했습니다: $settlementId" }
        settlementExpenseJpaRepository.insertShares(settlementId)
    }

    override fun saveSettlementResult(
        totals: List<SettlementTotal>,
        balances: List<SettlementBalance>,
    ) {
        settlementTotalJpaRepository.saveAllAndFlush(totals)
        settlementBalanceJpaRepository.saveAllAndFlush(balances)
    }

    override fun saveTransfers(transfers: List<Transfer>): List<Long> {
        if (transfers.isEmpty()) {
            return emptyList()
        }
        return transferJpaRepository.saveAllAndFlush(transfers).map { checkNotNull(it.id) }
    }

    override fun publishSettlement(
        settlementId: Long,
        status: SettlementStatus,
        now: Instant,
    ) {
        require(status == SettlementStatus.IN_PROGRESS || status == SettlementStatus.COMPLETED) { "발행 상태가 아닙니다: $status" }
        // 호출하는 쪽이 행을 잠그고 확인했으므로 0건이면 확인과 쓰기가 어긋난 것입니다. 예외로 포함 지출 연결과 송금 관계 저장까지 롤백합니다.
        check(
            settlementJpaRepository.publish(settlementId, status, now, SettlementStatus.DRAFT) == 1,
        ) { "발행할 준비 정산이 없습니다: $settlementId" }
    }

    override fun findTransfer(transferId: Long): Transfer? = transferJpaRepository.findByIdOrNull(transferId)

    override fun recordTransferReceipt(
        transferId: Long,
        now: Instant,
    ) {
        // 호출하는 쪽이 정산 행을 잠그고 확인했으므로 0건이면 확인과 쓰기가 어긋난 것입니다. 예외로 트랜잭션을 롤백합니다.
        check(transferJpaRepository.recordReceipt(transferId, now) == 1) { "수령을 확인할 송금 관계가 없습니다: $transferId" }
    }

    override fun findUnreceivedReceiverIds(settlementId: Long): List<Long> = transferJpaRepository.findUnreceivedReceiverIds(settlementId)

    override fun countIncompleteTransfers(tripMemberIds: Collection<Long>): List<IncompleteTransferCountResult> =
        if (tripMemberIds.isEmpty()) {
            emptyList()
        } else {
            transferJpaRepository.countIncompleteTransfers(
                tripMemberIds,
                SettlementStatus.IN_PROGRESS,
            )
        }

    override fun completeSettlement(
        settlementId: Long,
        now: Instant,
    ) {
        // 호출하는 쪽이 행을 잠그고 확인했으므로 0건이면 확인과 쓰기가 어긋난 것입니다. 예외로 수령 확인 기록까지 롤백합니다.
        check(
            settlementJpaRepository.complete(settlementId, now, SettlementStatus.COMPLETED, SettlementStatus.IN_PROGRESS) == 1,
        ) { "완료할 정산중 정산이 없습니다: $settlementId" }
    }

    override fun existsReceivedTransfer(settlementId: Long): Boolean =
        transferJpaRepository.existsBySettlementIdAndReceivedAtIsNotNull(settlementId)

    override fun cancelSettlement(
        settlementId: Long,
        now: Instant,
    ) {
        // 호출하는 쪽이 행을 잠그고 확인했으므로 0건이면 확인과 쓰기가 어긋난 것입니다. 예외로 지출 점유 해제까지 롤백합니다.
        check(
            settlementJpaRepository.cancel(settlementId, now, SettlementStatus.CANCELED, SettlementStatus.IN_PROGRESS) == 1,
        ) { "취소할 정산중 정산이 없습니다: $settlementId" }
    }

    override fun existsActiveOrCompletedSettlement(tripId: Long): Boolean =
        settlementJpaRepository.existsByTripIdAndStatusIn(tripId, listOf(SettlementStatus.IN_PROGRESS, SettlementStatus.COMPLETED))

    override fun deleteWithdrawnMemberRecords(
        tripMemberIds: Collection<Long>,
        administeredTripIds: Collection<Long>,
        now: Instant,
    ): Map<Long, Long> {
        if (tripMemberIds.isEmpty()) {
            return emptyMap()
        }
        val settlements =
            settlementJpaRepository.findForUpdateByParticipants(
                tripMemberIds,
                PUBLISHED_STATUSES,
                SettlementStatus.DRAFT,
                administeredTripIds,
            )
        val preparations = settlements.filter { it.status == SettlementStatus.DRAFT }.associate { checkNotNull(it.id) to it.tripId }
        val settlementIds =
            settlements
                .filter { it.status == SettlementStatus.COMPLETED || it.status == SettlementStatus.CANCELED }
                .map { checkNotNull(it.id) }
        preparations.keys.forEach { deletePreparation(it, now) }
        if (settlementIds.isNotEmpty()) {
            // 잠근 정산은 모두 탈퇴 회원의 기록이 있어 찾은 것이므로, 지운 행 수를 세지 않고 모든 정산에 삭제 시각을 기록합니다.
            deleteRecords(settlementIds, tripMemberIds)
            settlementJpaRepository.recordRecordsDeleted(settlementIds, now)
        }
        return preparations
    }

    override fun deleteTransfersBetweenWithdrawnMembers(
        tripMemberIds: Collection<Long>,
        now: Instant,
    ): Int {
        if (tripMemberIds.isEmpty()) {
            return 0
        }
        val settlementIds =
            transferJpaRepository.findSettlementIdsBetweenWithdrawn(tripMemberIds, SettlementStatus.IN_PROGRESS, TripMemberStatus.WITHDRAWN)
        if (settlementIds.isEmpty()) {
            return 0
        }
        val deleted = transferJpaRepository.deleteBetweenWithdrawn(tripMemberIds, SettlementStatus.IN_PROGRESS, TripMemberStatus.WITHDRAWN)
        settlementJpaRepository.recordRecordsDeleted(settlementIds, now)
        return deleted
    }

    override fun findWithdrawnMemberRecords(cutoff: Instant): List<WithdrawnSettlementRecordResult> =
        settlementJpaRepository.findWithdrawnMemberRecords(
            TripMemberStatus.WITHDRAWN,
            listOf(SettlementStatus.COMPLETED, SettlementStatus.CANCELED),
            SettlementStatus.IN_PROGRESS,
            cutoff,
        )

    override fun deleteWithdrawnMemberRecords(
        settlementId: Long,
        tripMemberIds: Collection<Long>,
        now: Instant,
    ) {
        if (deleteRecords(listOf(settlementId), tripMemberIds) > 0) {
            settlementJpaRepository.recordRecordsDeleted(listOf(settlementId), now)
        }
    }

    override fun deleteWithdrawnPayerExpenses(
        settlementId: Long,
        tripMemberIds: Collection<Long>,
        now: Instant,
    ) {
        val deleted =
            settlementExpenseShareJpaRepository.deleteByPayers(listOf(settlementId), tripMemberIds) +
                settlementExpenseJpaRepository.deleteByPayers(listOf(settlementId), tripMemberIds)
        if (deleted > 0) {
            settlementJpaRepository.recordRecordsDeleted(listOf(settlementId), now)
        }
    }

    /** 송금 관계, 본인 부담액과 본인의 정산 결과를 지우고 지운 행 수의 합을 반환합니다. 결제한 포함 지출은 지우지 않습니다. */
    private fun deleteRecords(
        settlementIds: Collection<Long>,
        tripMemberIds: Collection<Long>,
    ): Int =
        transferJpaRepository.deleteByParticipants(settlementIds, tripMemberIds) +
            settlementExpenseShareJpaRepository.deleteByParticipants(settlementIds, tripMemberIds) +
            settlementBalanceJpaRepository.deleteByParticipants(settlementIds, tripMemberIds)

    companion object {
        private val PUBLISHED_STATUSES = listOf(SettlementStatus.IN_PROGRESS, SettlementStatus.COMPLETED, SettlementStatus.CANCELED)
    }
}
