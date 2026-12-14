package com.ject.module.expense.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseDraftListResult
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** 참여 중인 여행에 본인이 저장한 지출 임시저장본을 페이지 단위로 조회합니다. 여행 관리자도 다른 참여자의 지출 임시저장본은 볼 수 없습니다. */
@Service
class ListExpenseDraftsUseCase(
    private val tripRepository: TripRepository,
    private val expenseDraftRepository: ExpenseDraftRepository,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)이 아니면 403입니다.
     * 2. 요청한 회원이 이 여행에 저장한 지출 임시저장본을 마지막 임시 저장 시각의 역순, 같으면 지출 임시저장본 ID의 역순으로 정렬해 페이지로 나눕니다.
     *
     * 전체 건수와 페이지 항목이 같은 시점의 데이터를 보도록 `REPEATABLE READ` 읽기 전용 트랜잭션 하나로 조회합니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(
        memberId: Long,
        tripId: Long,
        page: Int,
        size: Int,
    ): ExpenseDraftListResult {
        tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val requester =
            tripRepository.findParticipants(tripId).firstOrNull { it.memberId == memberId && it.status == TripMemberStatus.MEMBER }
                ?: throw BusinessException(CommonErrorCode.FORBIDDEN)

        val offset = page.toLong() * size
        val totalElements = expenseDraftRepository.countMyTripDrafts(tripId, requester.tripMemberId)
        // 조회 시작 위치가 전체 건수 이상이거나 JPA가 받는 Int 범위를 넘으면 꺼낼 지출 임시저장본이 없으므로 조회하지 않습니다.
        val drafts =
            if (offset >= totalElements || offset > Int.MAX_VALUE) {
                emptyList()
            } else {
                expenseDraftRepository.findMyTripDrafts(tripId, requester.tripMemberId, offset.toInt(), size)
            }
        return ExpenseDraftListResult(items = drafts, totalElements = totalElements, hasNext = offset + size < totalElements)
    }
}
