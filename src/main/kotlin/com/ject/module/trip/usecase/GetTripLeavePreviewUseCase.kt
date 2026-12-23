package com.ject.module.trip.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.expense.domain.ExpenseSettlementCounts
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class GetTripLeavePreviewUseCase(
    private val tripRepository: TripRepository,
    private val expenseRepository: ExpenseRepository,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(
        memberId: Long,
        tripId: Long,
    ): ExpenseSettlementCounts {
        tripRepository.findTrip(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val me = tripRepository.findTripMember(tripId, memberId)
        if (me == null || me.status != TripMemberStatus.MEMBER || me.role == TripMemberRole.ADMIN) {
            throw BusinessException(CommonErrorCode.FORBIDDEN)
        }
        return expenseRepository.findMemberSettlementCounts(tripId, checkNotNull(me.id))
    }
}
