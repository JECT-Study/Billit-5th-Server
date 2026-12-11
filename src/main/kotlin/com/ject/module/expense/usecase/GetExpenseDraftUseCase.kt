package com.ject.module.expense.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.expense.domain.ExpenseDraftResult
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 참여 중인 여행에 본인이 저장한 지출 임시저장본의 입력값을 조회합니다. */
@Service
class GetExpenseDraftUseCase(
    private val tripRepository: TripRepository,
    private val expenseDraftRepository: ExpenseDraftRepository,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)이 아니면 403입니다.
     * 2. 지출 임시저장본이 없거나 요청한 회원이 이 여행에 저장한 지출 임시저장본이 아니면 404입니다. 다른 회원의 지출 임시저장본이 있는지는 알리지 않습니다.
     * 3. 저장한 결제자와 부담자가 여행을 나갔거나 탈퇴했어도 저장한 참여자 ID를 그대로 반환합니다.
     */
    @Transactional(readOnly = true)
    fun get(
        memberId: Long,
        tripId: Long,
        expenseDraftId: Long,
    ): ExpenseDraftResult {
        tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val requester =
            tripRepository.findParticipants(tripId).firstOrNull { it.memberId == memberId && it.status == TripMemberStatus.MEMBER }
                ?: throw BusinessException(CommonErrorCode.FORBIDDEN)

        return expenseDraftRepository.findMyDraft(expenseDraftId, tripId, requester.tripMemberId)
            ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
    }
}
