package com.ject.module.trip.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 관리자가 아닌 로그인 참여자가 여행에서 나갑니다. 미정산 지출이 있어도 나갈 수 있고, 나간 여행은 그 회원의 여행 목록에서 빠집니다.
 *
 * 참여 정보는 지우지 않고 나간 상태와 나간 시각만 저장해 지출과 정산에서 계속 참조합니다. 나간 회원이 이 여행에 저장한 지출 임시저장본은 함께 지웁니다.
 * 여행 행을 잠가서 확정 요청과 차례로 처리합니다. 나가기가 먼저 끝나면 빈자리가 생겨 뒤의 확정은 확정하지 않습니다.
 * 같은 잠금으로 지출 임시저장본 생성과도 차례로 처리하므로, 나가기 전에 커밋한 지출 임시저장본은 지우고 나간 뒤의 생성은 거절됩니다.
 */
@Service
class LeaveTripUseCase(
    private val tripRepository: TripRepository,
    private val expenseDraftRepository: ExpenseDraftRepository,
    private val clock: Clock,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404입니다.
     * 2. 요청한 회원이 이 여행에 저장한 지출 임시저장본을 모두 지웁니다. 다른 참여자의 지출 임시저장본은 남깁니다.
     * 3. 참여 정보를 잠가 읽고, 참여 중(`MEMBER`)이 아니면 403입니다. 이미 나간 회원과 탈퇴한 회원도 403이며, 이때 2의 삭제는 롤백됩니다.
     * 4. 관리자는 나갈 수 없어 403입니다. 관리자는 여행을 삭제해야 여행에서 나갈 수 있습니다.
     * 5. 참여 정보를 나간 상태로 바꿉니다.
     *
     * 지출 임시저장본을 참여 정보보다 먼저 잠급니다. 같은 회원의 탈퇴와 `expenseDraftId`를 보낸 지출 생성도 지출 임시저장본을 먼저 잠그고 참여 정보를 바꾸거나 잠그므로,
     * 요청이 겹쳐도 같은 순서로 행을 잠가 교착이 나지 않습니다. 참여 정보는 잠근 뒤에 처음 읽으므로, 그사이 커밋한 탈퇴를 나간 상태로 덮어쓰지 않습니다.
     */
    @Transactional
    fun leave(
        memberId: Long,
        tripId: Long,
    ) {
        tripRepository.findTripForUpdate(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        expenseDraftRepository.deleteLeavingMemberDrafts(tripId, memberId)
        val me = tripRepository.findTripMemberForUpdate(tripId, memberId)
        if (me == null || me.status != TripMemberStatus.MEMBER || me.role == TripMemberRole.ADMIN) {
            throw BusinessException(CommonErrorCode.FORBIDDEN)
        }

        me.leave(clock.instant())
    }
}
