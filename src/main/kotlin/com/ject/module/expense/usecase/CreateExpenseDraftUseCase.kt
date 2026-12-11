package com.ject.module.expense.usecase

import com.ject.global.error.BusinessException
import com.ject.module.expense.domain.ExpenseDraftIdempotencyKeyDuplicatedException
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.expense.domain.ExpenseDraftResult
import com.ject.module.expense.domain.ExpenseErrorCode
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.expense.implement.ExpenseDraftCreator
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import java.util.UUID

/**
 * 확정된 여행에 참여 중인 회원이 지출 입력값을 지출 임시저장본으로 저장합니다. 같은 회원이 같은 고유키로 다시 요청하면 새로 만들지 않고 처음 만든 지출 임시저장본의 현재 값을 반환합니다.
 *
 * 이 UseCase는 전체를 묶는 트랜잭션을 열지 않습니다. 같은 고유키의 요청이 동시에 오면 늦은 요청은 유니크 제약 위반으로 실패하는데,
 * PostgreSQL은 그 트랜잭션에서 더 조회할 수 없습니다. 그래서 확인과 저장은 [ExpenseDraftCreator]의 트랜잭션으로 묶고, 위반이 나면 그 트랜잭션이 롤백된 뒤 먼저 저장된 지출 임시저장본을 다시 조회합니다.
 */
@Service
class CreateExpenseDraftUseCase(
    private val expenseDraftCreator: ExpenseDraftCreator,
    private val expenseDraftRepository: ExpenseDraftRepository,
    private val tripRepository: TripRepository,
) {
    /**
     * 확인 순서와 응답은 [ExpenseDraftCreator.create]를 따릅니다. [command]의 필드 사이 조건과 참여자의 소속은 확인하지 않습니다.
     *
     * 저장이 고유키 중복으로 실패하면 먼저 저장된 지출 임시저장본을 잠금 없이 다시 조회합니다. 이 여행에서 요청한 회원이 저장한 지출 임시저장본이면 그 값을 반환하고,
     * 다른 회원이나 다른 여행의 지출 임시저장본이거나 그사이 지워져 찾을 수 없으면 409 `EXPENSE_IDEMPOTENCY_KEY_REUSED`입니다. 이 조회에서는 저장하지 않습니다.
     */
    fun create(
        memberId: Long,
        tripId: Long,
        idempotencyKey: UUID,
        command: SaveExpenseDraftCommand,
    ): ExpenseDraftResult =
        try {
            expenseDraftCreator.create(memberId, tripId, idempotencyKey, command)
        } catch (exception: ExpenseDraftIdempotencyKeyDuplicatedException) {
            val createdDraft = expenseDraftRepository.findDraftByIdempotencyKey(idempotencyKey)
            if (createdDraft == null ||
                createdDraft.tripId != tripId ||
                tripRepository.findParticipants(tripId).none {
                    it.tripMemberId == createdDraft.createdByTripMemberId &&
                        it.memberId == memberId
                }
            ) {
                throw BusinessException(ExpenseErrorCode.IDEMPOTENCY_KEY_REUSED, exception)
            }
            createdDraft
        }
}
