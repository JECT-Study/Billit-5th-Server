package com.ject.module.trip.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.trip.domain.TripErrorCode
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 관리자가 여행을 삭제합니다. 다른 참여자가 있어도 삭제할 수 있고, 삭제한 여행은 모든 참여자의 목록, 상세 조회와 초대 코드에서 빠집니다.
 *
 * 행은 남기고 삭제 시각만 저장합니다. 삭제한 여행의 생성 고유키로 다시 생성을 요청하면 409 `TRIP_IDEMPOTENCY_KEY_REUSED`가 됩니다.
 * 지출 저장도 같은 여행 행을 잠그므로, 삭제와 지출 저장이 동시에 들어와도 지출이 남은 여행은 삭제되지 않습니다.
 * 정산 준비 시작은 여행 행을 잠그지 않지만, `DRAFT`를 만들려면 삭제되지 않은 지출을 점유해야 하고 그 지출이 있으면 삭제가 409로 거절됩니다.
 * 반대로 삭제가 먼저 끝나 지출이 없으면 점유 수가 모자라 준비 시작이 409로 롤백되므로, 삭제와 준비 시작이 동시에 들어와도 정산이 남은 여행은 삭제되지 않습니다.
 * 지출 임시저장본은 지출 기록으로 세지 않고 삭제할 때 함께 지웁니다. 지출 임시저장본 생성은 같은 여행 행을 공유 잠금으로 기다리므로 삭제 뒤에 남는 지출 임시저장본이 없습니다.
 */
@Service
class DeleteTripUseCase(
    private val tripRepository: TripRepository,
    private val expenseRepository: ExpenseRepository,
    private val expenseDraftRepository: ExpenseDraftRepository,
    private val settlementRepository: SettlementRepository,
    private val clock: Clock,
) {
    /**
     * 1. 여행이 없거나 이미 삭제됐으면 404입니다. 삭제 응답을 받지 못해 다시 보낸 요청도 같습니다.
     * 2. 요청한 회원이 이 여행의 관리자가 아니면 403입니다.
     * 3. 삭제되지 않은 지출이 있거나 진행 중이거나 완료한 정산(`IN_PROGRESS`, `COMPLETED`)이 있으면 409 `TRIP_RECORDS_EXIST`입니다.
     *    발행 뒤 취소한 `CANCELED` 정산과 논리 삭제한 `DRAFT`는 정산 기록으로 세지 않으며, 취소한 정산의 행은 여행을 삭제해도 남깁니다.
     * 4. 여행을 삭제하고 비로그인 참여자의 이름과 모든 참여자가 이 여행에 저장한 지출 임시저장본을 지웁니다.
     *    취소한 정산서는 이름을 지운 비로그인 참여자를 '탈퇴한 사용자 N'으로 부릅니다.
     */
    @Transactional
    fun delete(
        memberId: Long,
        tripId: Long,
    ) {
        val trip = tripRepository.findTripForUpdate(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        if (tripRepository.findTripMember(tripId, memberId)?.role != TripMemberRole.ADMIN) {
            throw BusinessException(CommonErrorCode.FORBIDDEN)
        }
        if (expenseRepository.existsActiveExpense(tripId) || settlementRepository.existsActiveOrCompletedSettlement(tripId)) {
            throw BusinessException(TripErrorCode.RECORDS_EXIST)
        }

        val now = clock.instant()
        trip.delete(now)
        tripRepository.withdrawGuests(listOf(tripId), now)
        expenseDraftRepository.deleteTripDrafts(tripId)
    }
}
