package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.settlement.domain.SettlementBalance
import com.ject.module.settlement.domain.SettlementDetailResult
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.SettlementTargetExpense
import com.ject.module.settlement.domain.SettlementTotal
import com.ject.module.settlement.domain.Transfer
import com.ject.module.settlement.event.SettlementConfirmed
import com.ject.module.settlement.implement.SettlementCalculator
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * 정산 준비를 시작한 관리자가 미리보기로 확인한 정산 방식으로 정산을 확정해 발행합니다.
 *
 * 미리보기는 계산 결과를 저장하지 않으므로, 점유한 지출을 다시 읽어 같은 계산기로 계산한 결과를 저장합니다.
 */
@Service
class ConfirmSettlementUseCase(
    private val tripRepository: TripRepository,
    private val settlementRepository: SettlementRepository,
    private val expenseRepository: ExpenseRepository,
    private val settlementCalculator: SettlementCalculator,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)인 관리자가 아니면 403입니다.
     * 2. 정산 행을 잠그며, 정산이 없거나 이 여행의 정산이 아니면 404입니다.
     *    같은 정산의 확정, 미리보기, 연장, 취소와 만료 정리는 모두 이 행 잠금을 먼저 얻으므로 한 번에 하나만 진행합니다.
     * 3. 잠금을 얻은 뒤의 서버 시각으로, 논리 삭제됐거나 `DRAFT`가 아니거나(이미 발행됨), 요청한 관리자가 시작한 준비가 아니거나,
     *    [lockToken]이 다르거나, 만료 시각이 현재 시각 이하이면 409 `SETTLEMENT_PREPARATION_INVALID`입니다.
     *    이미 발행한 정산을 같은 토큰으로 다시 확정해도 여기서 거절하므로 포함 지출 연결과 송금 관계를 두 번 저장하지 않습니다.
     * 4. 미리보기로 저장한 정산 방식이 없거나 [settlementMethod]와 다르면 409 `SETTLEMENT_PREVIEW_MISMATCH`입니다.
     * 5. 이 정산이 점유한 지출의 결제액과 부담액을 읽어 [settlementMethod]로 계산합니다. 지출에 저장된 금액만 쓰고 새 환율을 적용하지 않습니다.
     *    정산 행을 잠근 동안에는 취소와 만료 정리가 점유를 풀지 못하고 점유된 지출은 수정하거나 삭제할 수 없으므로,
     *    방식이 같으면 마지막 미리보기와 같은 결과입니다.
     * 6. 점유한 지출마다 포함 지출 스냅샷과 부담액 스냅샷을, 정산 통화별 총액과 참여자별 결제액과 부담액을, 금액이 0보다 큰 송금 관계마다 송금 관계를 저장합니다.
     * 7. 송금 관계가 있으면 `IN_PROGRESS`, 없으면 `COMPLETED`로 발행하며 발행 시각을 기록하고 준비 잠금의 만료 시각을 비웁니다.
     *    지출의 점유(`settlement_id`)는 풀지 않습니다. 발행한 정산의 지출도 수정하거나 삭제할 수 없어야 하기 때문입니다.
     *    `COMPLETED`로 발행하면 수령 확인으로 완료할 때처럼 정산 결과에 있는 탈퇴 회원의 송금 관계, 부담액 스냅샷과 정산 결과를 지우고
     *    `records_deleted_at`을 발행 시각으로 기록합니다. 정산 총액과 남은 참여자의 정산 결과는 6에서 저장한 그대로입니다.
     *
     * 8. 송금 관계가 있으면 [SettlementConfirmed]를 발행합니다. 알림은 커밋한 뒤 따로 저장하므로, 알림 처리가 실패해도 확정은 되돌리지 않습니다.
     *
     * 6과 7은 삭제까지 한 트랜잭션에서 함께 반영되며, 하나라도 실패하면 모두 롤백해 준비 상태 그대로 남습니다.
     * 대상 지출이 없거나 부담액 합계가 결제액과 다른 지출처럼 저장된 값이 어긋나 계산할 수 없으면 예외로 롤백합니다.
     *
     * 응답은 발행 정산 상세(SETTLE-09)와 같이 탈퇴 회원을 다룹니다. 탈퇴 회원의 개인 정산서는 다른 참여자에게 보여 주지 않으므로 정산서 조회 대상에서 빼고,
     * 송금인과 수령인이 모두 탈퇴한 송금 관계는 저장하되 응답에서 뺍니다. 정산 상태는 응답에서 뺀 송금 관계까지 세어 정합니다.
     * 송금 관계는 수령인이 참여 중인 회원(`MEMBER`)일 때만 수령을 확인할 수 있습니다.
     * 탈퇴와 수령 가능 여부는 1에서 읽은 참여자 상태로 정합니다. 확정은 참여자 행을 잠그지 않으므로, 정산 행 잠금을 기다리는 동안 바뀐 상태는 반영하지 않습니다.
     */
    @Transactional
    fun confirm(
        memberId: Long,
        tripId: Long,
        settlementId: Long,
        lockToken: UUID,
        settlementMethod: SettlementMethod,
    ): SettlementDetailResult {
        tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val participants = tripRepository.findParticipants(tripId)
        val admin =
            participants.firstOrNull {
                it.memberId == memberId && it.status == TripMemberStatus.MEMBER && it.role == TripMemberRole.ADMIN
            } ?: throw BusinessException(CommonErrorCode.FORBIDDEN)
        val settlement = settlementRepository.findSettlementForUpdate(settlementId)
        if (settlement == null || settlement.tripId != tripId) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        val now = clock.instant()
        val expiresAt = settlement.preparationLockExpiresAt
        if (settlement.isDeleted() ||
            settlement.status != SettlementStatus.DRAFT ||
            settlement.preparationLockOwnerTripMemberId != admin.tripMemberId ||
            settlement.preparationLockToken != lockToken ||
            expiresAt == null ||
            !expiresAt.isAfter(now)
        ) {
            throw BusinessException(SettlementErrorCode.PREPARATION_INVALID)
        }
        if (settlement.settlementMethod != settlementMethod) {
            throw BusinessException(SettlementErrorCode.PREVIEW_MISMATCH)
        }

        val expenses =
            expenseRepository.findExpenseAmountsBySettlementId(settlementId).map { expense ->
                SettlementTargetExpense(
                    expenseId = expense.expenseId,
                    currency = expense.currency,
                    amount = expense.amount,
                    krwAmount = expense.krwAmount,
                    payerTripMemberId = expense.payerTripMemberId,
                    shares =
                        expense.shares.map {
                            SettlementTargetExpense.Share(tripMemberId = it.tripMemberId, amount = it.amount, krwAmount = it.krwAmount)
                        },
                )
            }
        val calculation = settlementCalculator.calculate(settlementMethod, expenses)

        // DB는 마이크로초까지 저장하므로, 응답의 발행 시각이 저장한 값과 같도록 저장 전에 맞춥니다.
        val publishedAt = now.truncatedTo(ChronoUnit.MICROS)
        settlementRepository.saveSettlementExpenses(settlementId, tripId, expenses.map { it.expenseId }, publishedAt)
        settlementRepository.saveSettlementResult(
            totals =
                calculation.totals.map {
                    SettlementTotal(
                        settlementId = settlementId,
                        currency = it.currency.name,
                        amount = it.amount,
                        expenseCount = it.expenseCount,
                    )
                },
            balances =
                calculation.balances.map {
                    SettlementBalance(
                        settlementId = settlementId,
                        tripMemberId = it.tripMemberId,
                        currency = it.currency.name,
                        paidAmount = it.paidAmount,
                        shareAmount = it.shareAmount,
                    )
                },
        )
        val transferIds =
            settlementRepository.saveTransfers(
                calculation.transfers.map {
                    Transfer(
                        settlementId = settlementId,
                        tripId = tripId,
                        senderTripMemberId = it.senderTripMemberId,
                        receiverTripMemberId = it.receiverTripMemberId,
                        currency = it.currency.name,
                        amount = it.amount,
                        receivedAt = null,
                    )
                },
            )
        val status = if (calculation.transfers.isEmpty()) SettlementStatus.COMPLETED else SettlementStatus.IN_PROGRESS
        settlementRepository.publishSettlement(settlementId, status, publishedAt)
        val statuses = participants.associate { it.tripMemberId to it.status }
        val isWithdrawn = { tripMemberId: Long -> statuses[tripMemberId] == TripMemberStatus.WITHDRAWN }
        val deletedTripMemberIds =
            if (status == SettlementStatus.COMPLETED) {
                calculation.balances
                    .map { it.tripMemberId }
                    .distinct()
                    .filter(isWithdrawn)
            } else {
                emptyList()
            }
        if (deletedTripMemberIds.isNotEmpty()) {
            settlementRepository.deleteWithdrawnMemberRecords(settlementId, deletedTripMemberIds, publishedAt)
        }
        if (calculation.transfers.isNotEmpty()) {
            eventPublisher.publishEvent(
                SettlementConfirmed(
                    tripId = tripId,
                    settlementId = settlementId,
                    transferTripMemberIds =
                        calculation.transfers
                            .flatMap {
                                listOf(
                                    it.senderTripMemberId,
                                    it.receiverTripMemberId,
                                )
                            }.toSet(),
                ),
            )
        }

        return SettlementDetailResult(
            settlementId = settlementId,
            tripId = tripId,
            status = status,
            settlementMethod = settlementMethod,
            expenseCount = expenses.size,
            createdAt = publishedAt,
            totals =
                calculation.totals.map {
                    SettlementDetailResult.Total(
                        currency = it.currency,
                        amount = BigDecimal.valueOf(it.amount, it.currency.fractionDigits),
                    )
                },
            hasDeletedRecords = deletedTripMemberIds.isNotEmpty(),
            tripMemberIds =
                calculation.balances
                    .map { it.tripMemberId }
                    .distinct()
                    .filterNot(isWithdrawn),
            transfers =
                calculation.transfers
                    .zip(transferIds)
                    .filterNot { (transfer, _) -> isWithdrawn(transfer.senderTripMemberId) && isWithdrawn(transfer.receiverTripMemberId) }
                    .map { (transfer, transferId) ->
                        SettlementDetailResult.Transfer(
                            transferId = transferId,
                            senderTripMemberId = transfer.senderTripMemberId,
                            receiverTripMemberId = transfer.receiverTripMemberId,
                            currency = transfer.currency,
                            amount = BigDecimal.valueOf(transfer.amount, transfer.currency.fractionDigits),
                            receivedAt = null,
                            isReceivable = statuses[transfer.receiverTripMemberId] == TripMemberStatus.MEMBER,
                        )
                    },
        )
    }
}
