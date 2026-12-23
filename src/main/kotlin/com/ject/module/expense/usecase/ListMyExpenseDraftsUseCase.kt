package com.ject.module.expense.usecase

import com.ject.module.expense.domain.ExpenseDraftListResult
import com.ject.module.expense.domain.ExpenseDraftRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** 회원이 참여 중인 모든 여행에 저장한 본인의 지출 임시저장본을 한 목록으로 페이지 단위 조회합니다. 내 공간의 `내 지출 임시저장`에 씁니다. */
@Service
class ListMyExpenseDraftsUseCase(
    private val expenseDraftRepository: ExpenseDraftRepository,
) {
    /**
     * 1. 참여 중(`MEMBER`)인 삭제되지 않은 여행의 지출 임시저장본만 조회합니다. 나간 여행과 삭제된 여행의 지출 임시저장본은 그때 지웠으므로 남아 있지 않습니다.
     * 2. 같은 여행의 지출 임시저장본이 이어지도록 최근에 만든 여행의 지출 임시저장본부터 반환하며, 정렬은 [ExpenseDraftRepository.findMemberDrafts]를 따릅니다.
     *    여행별 묶음으로 나누지 않고 앱이 여행 ID와 이름으로 묶어 표시합니다.
     *
     * 전체 건수와 페이지 항목이 같은 시점의 데이터를 보도록 `REPEATABLE READ` 읽기 전용 트랜잭션 하나로 조회합니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(
        memberId: Long,
        page: Int,
        size: Int,
    ): ExpenseDraftListResult {
        val offset = page.toLong() * size
        val totalElements = expenseDraftRepository.countMemberDrafts(memberId)
        // 조회 시작 위치가 전체 건수 이상이거나 JPA가 받는 Int 범위를 넘으면 꺼낼 지출 임시저장본이 없으므로 조회하지 않습니다.
        val drafts =
            if (offset >= totalElements || offset > Int.MAX_VALUE) {
                emptyList()
            } else {
                expenseDraftRepository.findMemberDrafts(memberId, offset.toInt(), size)
            }
        return ExpenseDraftListResult(items = drafts, totalElements = totalElements, hasNext = offset + size < totalElements)
    }
}
