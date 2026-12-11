package com.ject.module.expense.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.expense.domain.ExpenseDraftResult
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 참여 중인 여행에 본인이 저장한 지출 임시저장본을 다시 저장합니다. 생략한 필드도 기존 값을 남기지 않고 입력값 전체를 바꿉니다. */
@Service
class UpdateExpenseDraftUseCase(
    private val tripRepository: TripRepository,
    private val expenseDraftRepository: ExpenseDraftRepository,
    private val clock: Clock,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)이 아니면 403입니다.
     * 2. 요청한 회원이 이 여행에 저장한 지출 임시저장본의 입력값 전체를 [command]로 바꾸고 마지막 임시 저장 시각을 지금으로 기록합니다.
     *    바꾼 행이 없으면 지출 임시저장본이 없거나 다른 회원의 것이거나 이미 지운 것이므로 새로 만들지 않고 404입니다.
     * 3. 지출 임시저장본에는 수정 잠금이 없습니다. 같은 지출 임시저장본의 수정이 겹치면 나중에 커밋한 값이 남습니다.
     *
     * 수정한 값을 같은 트랜잭션에서 다시 읽어 DB에 저장된 값 그대로 반환합니다.
     */
    @Transactional
    fun update(
        memberId: Long,
        tripId: Long,
        expenseDraftId: Long,
        command: SaveExpenseDraftCommand,
    ): ExpenseDraftResult {
        tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val requester =
            tripRepository.findParticipants(tripId).firstOrNull { it.memberId == memberId && it.status == TripMemberStatus.MEMBER }
                ?: throw BusinessException(CommonErrorCode.FORBIDDEN)

        if (!expenseDraftRepository.updateMyDraft(expenseDraftId, tripId, requester.tripMemberId, command, clock.instant())) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        return checkNotNull(expenseDraftRepository.findMyDraft(expenseDraftId, tripId, requester.tripMemberId))
    }
}
