package com.ject.module.expense.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.CreateExpenseCommand
import com.ject.module.expense.domain.ExpenseDetailResult
import com.ject.module.expense.domain.ExpenseErrorCode
import com.ject.module.expense.domain.ExpenseIdempotencyKeyDuplicatedException
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.expense.implement.ExpenseCalculator
import com.ject.module.expense.implement.ExpenseCreator
import com.ject.module.expense.implement.ExpenseDetailReader
import com.ject.module.expense.implement.ExpenseRateSnapshotValidator
import com.ject.module.expense.implement.ExpenseShareValidator
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import com.ject.module.trip.domain.TripStatus
import org.springframework.stereotype.Service
import java.util.UUID

/**
 * 확정된 여행에 참여 중인 회원이 지출을 등록합니다. 같은 회원이 같은 고유키로 다시 요청하면 새로 만들지 않고 처음 만든 지출의 현재 상세를 반환합니다.
 *
 * 이 UseCase는 전체를 묶는 트랜잭션을 열지 않습니다. 같은 고유키의 요청이 동시에 오면 늦은 요청은 유니크 제약 위반으로 실패하는데,
 * PostgreSQL은 그 트랜잭션에서 더 조회할 수 없습니다. 그래서 저장만 [ExpenseCreator]의 트랜잭션으로 묶고, 위반이 나면 그 트랜잭션이 롤백된 뒤 먼저 저장된 지출을 다시 조회합니다.
 * 여행과 참여자는 여행 업무의 Repository에서 값으로 받습니다.
 */
@Service
class CreateExpenseUseCase(
    private val tripRepository: TripRepository,
    private val expenseRepository: ExpenseRepository,
    private val expenseShareValidator: ExpenseShareValidator,
    private val expenseRateSnapshotValidator: ExpenseRateSnapshotValidator,
    private val expenseCalculator: ExpenseCalculator,
    private val expenseCreator: ExpenseCreator,
    private val expenseDetailReader: ExpenseDetailReader,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)이 아니면 403입니다. 나간 회원도 403입니다.
     * 2. 고유키로 만든 지출이 이미 있으면 저장하지 않습니다. 이 여행에서 요청한 회원이 기록한 삭제되지 않은 지출이면 그 지출의 현재 상세를 반환하고,
     *    아니면 409 `EXPENSE_IDEMPOTENCY_KEY_REUSED`입니다. 요청 내용은 처음 요청과 비교하지 않습니다.
     * 3. 확정 전 여행이면 409 `EXPENSE_TRIP_NOT_CONFIRMED`입니다.
     * 4. 분배 방식과 부담자 입력의 조합, 결제자와 부담자의 참여 상태는 [ExpenseShareValidator]를 따릅니다. 생성에는 그대로 둘 기존 참여자가 없습니다.
     * 5. 환율 제공 기관과 기준일은 [ExpenseRateSnapshotValidator]를 따릅니다.
     * 6. 금액 검증과 부담액 계산은 [ExpenseCalculator]를 따르고, 요청한 회원을 기록자로 지출을 저장합니다.
     *    본인이 현금이나 트래블 카드로 결제한 외화 지출의 환율을 직접 입력했으면 [ExpenseCreator.autoSaveManualExchangeRate]에 따라
     *    같은 트랜잭션에서 개인 환율도 저장합니다.
     *    [expenseDraftId]가 요청한 회원이 이 여행에 저장한 지출 임시저장본이면 같은 트랜잭션에서 그 지출 임시저장본을 지웁니다. 아니면 무시합니다.
     * 7. 저장이 고유키 중복으로 실패하면 같은 키의 요청이 먼저 저장된 것이므로 2번처럼 처리합니다. 2번과 7번은 지출 임시저장본을 지우지 않습니다.
     */
    fun create(
        memberId: Long,
        tripId: Long,
        idempotencyKey: UUID,
        command: CreateExpenseCommand,
        expenseDraftId: Long? = null,
    ): ExpenseDetailResult {
        val tripStatus = tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val participants = tripRepository.findParticipants(tripId)
        val recorder =
            participants.firstOrNull { it.memberId == memberId && it.status == TripMemberStatus.MEMBER }
                ?: throw BusinessException(CommonErrorCode.FORBIDDEN)

        val createdExpenseId = findCreatedExpenseId(tripId, recorder.tripMemberId, idempotencyKey)
        if (createdExpenseId != null) {
            return expenseDetailReader.read(createdExpenseId)
        }

        if (tripStatus != TripStatus.CONFIRMED) {
            throw BusinessException(ExpenseErrorCode.TRIP_NOT_CONFIRMED)
        }
        expenseShareValidator.validate(command, participants, retainedPayerTripMemberId = null, retainedShareTripMemberIds = emptySet())
        expenseRateSnapshotValidator.validate(command)
        val calculation = expenseCalculator.calculate(command)

        val expenseId =
            try {
                expenseCreator.create(memberId, tripId, recorder.tripMemberId, idempotencyKey, command, calculation, expenseDraftId)
            } catch (exception: ExpenseIdempotencyKeyDuplicatedException) {
                // 위반 뒤 조회했는데 지출이 없으면 먼저 저장된 지출을 확인할 수 없으므로 재사용한 키와 같이 거절합니다.
                findCreatedExpenseId(tripId, recorder.tripMemberId, idempotencyKey)
                    ?: throw BusinessException(ExpenseErrorCode.IDEMPOTENCY_KEY_REUSED, exception)
            }
        return expenseDetailReader.read(expenseId)
    }

    /** 고유키로 만든 지출이 없으면 `null`을 반환합니다. 이 여행에서 요청한 회원이 기록한 삭제되지 않은 지출이 아니면 기존 지출 정보를 주지 않고 409로 거절합니다. */
    private fun findCreatedExpenseId(
        tripId: Long,
        recorderTripMemberId: Long,
        idempotencyKey: UUID,
    ): Long? {
        val expense = expenseRepository.findExpenseByIdempotencyKey(idempotencyKey) ?: return null
        if (expense.isDeleted() || expense.tripId != tripId || expense.createdByTripMemberId != recorderTripMemberId) {
            throw BusinessException(ExpenseErrorCode.IDEMPOTENCY_KEY_REUSED)
        }
        return checkNotNull(expense.id)
    }
}
