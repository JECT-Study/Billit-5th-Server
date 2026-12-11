package com.ject.module.expense.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 참여 중인 여행에 본인이 저장한 지출 임시저장본을 바로 지웁니다. 지운 지출 임시저장본과 그 고유키는 복구하지 않습니다. */
@Service
class DeleteExpenseDraftUseCase(
    private val tripRepository: TripRepository,
    private val expenseDraftRepository: ExpenseDraftRepository,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)이 아니면 403입니다.
     * 2. 요청한 회원이 이 여행에 저장한 지출 임시저장본을 지웁니다. 지운 행이 없으면 지출 임시저장본이 없거나 다른 회원의 것이거나 이미 지운 것이므로 404입니다.
     */
    @Transactional
    fun delete(
        memberId: Long,
        tripId: Long,
        expenseDraftId: Long,
    ) {
        tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val requester =
            tripRepository.findParticipants(tripId).firstOrNull { it.memberId == memberId && it.status == TripMemberStatus.MEMBER }
                ?: throw BusinessException(CommonErrorCode.FORBIDDEN)

        if (!expenseDraftRepository.deleteMyDraft(expenseDraftId, tripId, requester.tripMemberId)) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
    }
}
