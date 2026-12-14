package com.ject.module.expense.implement

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseDraft
import com.ject.module.expense.domain.ExpenseDraftIdempotencyKeyDuplicatedException
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.expense.domain.ExpenseDraftResult
import com.ject.module.expense.domain.ExpenseErrorCode
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.member.domain.MemberRepository
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import com.ject.module.trip.domain.TripStatus
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Component
class ExpenseDraftCreator(
    private val memberRepository: MemberRepository,
    private val tripRepository: TripRepository,
    private val expenseDraftRepository: ExpenseDraftRepository,
) {
    /**
     * 회원 행과 여행 행에 차례로 공유 잠금을 건 뒤 확인하고, 확인을 통과하면 [command]를 요청한 회원의 새 지출 임시저장본으로 저장해 저장된 값을 반환합니다.
     *
     * 1. 회원이 탈퇴했으면 401, 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)이 아니면 403입니다.
     * 2. 고유키로 만든 지출 임시저장본이 이미 있으면 저장하지 않습니다. 이 여행에서 요청한 회원이 저장한 지출 임시저장본이면 그 지출 임시저장본의 현재 값을 반환하고,
     *    아니면 409 `EXPENSE_IDEMPOTENCY_KEY_REUSED`입니다. 요청 내용은 처음 요청과 비교하지 않습니다.
     * 3. 확정 전 여행이면 409 `EXPENSE_TRIP_NOT_CONFIRMED`입니다.
     * 4. 같은 고유키의 지출 임시저장본이 먼저 저장됐으면 [ExpenseDraftIdempotencyKeyDuplicatedException]으로 롤백합니다. 기존 지출 임시저장본 조회는 호출하는 쪽이 이 트랜잭션 밖에서 합니다.
     *
     * 두 잠금은 회원 탈퇴, 여행 나가기, 여행 삭제와 관리자 탈퇴가 지출 임시저장본을 지우는 트랜잭션과 차례를 맞춥니다.
     * 그 요청들이 먼저 커밋되면 잠금을 얻은 뒤 읽은 상태로 거절하고, 이 트랜잭션이 먼저 커밋되면 그 요청들이 저장한 지출 임시저장본을 지웁니다.
     */
    @Transactional
    fun create(
        memberId: Long,
        tripId: Long,
        idempotencyKey: UUID,
        command: SaveExpenseDraftCommand,
    ): ExpenseDraftResult {
        if (!memberRepository.lockIfNotWithdrawn(memberId)) {
            throw BusinessException(CommonErrorCode.UNAUTHORIZED)
        }
        val tripStatus = tripRepository.findTripStatusForShare(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val requester =
            tripRepository.findParticipants(tripId).firstOrNull { it.memberId == memberId && it.status == TripMemberStatus.MEMBER }
                ?: throw BusinessException(CommonErrorCode.FORBIDDEN)

        val createdDraft = expenseDraftRepository.findDraftByIdempotencyKey(idempotencyKey)
        if (createdDraft != null) {
            if (createdDraft.tripId != tripId || createdDraft.createdByTripMemberId != requester.tripMemberId) {
                throw BusinessException(ExpenseErrorCode.IDEMPOTENCY_KEY_REUSED)
            }
            return createdDraft
        }
        if (tripStatus != TripStatus.CONFIRMED) {
            throw BusinessException(ExpenseErrorCode.TRIP_NOT_CONFIRMED)
        }

        val expenseDraftId = expenseDraftRepository.saveDraft(ExpenseDraft.create(tripId, requester.tripMemberId, idempotencyKey, command))
        return checkNotNull(expenseDraftRepository.findDraft(expenseDraftId))
    }
}
