package com.ject.module.expense.domain

import java.time.Instant
import java.util.UUID

/**
 * 지출 임시저장본(`expense_draft`)을 저장하고 조회합니다. 지출 임시저장본은 지출과 분리해 저장하므로 지출 목록, 누적액과 정산은 이 Repository를 쓰지 않습니다.
 *
 * 본인 지출 임시저장본의 조회, 수정과 삭제는 지출 임시저장본 ID, 여행 ID와 저장한 참여자 ID가 모두 맞는 행만 다룹니다.
 * 여행 나가기, 여행 삭제와 회원 탈퇴는 이 Repository의 삭제 메서드로 지출 임시저장본을 함께 지웁니다.
 */
interface ExpenseDraftRepository {
    /**
     * 새 지출 임시저장본을 저장하고 지출 임시저장본 ID를 반환합니다.
     *
     * - 같은 고유키의 지출 임시저장본이 이미 저장돼 있어 `uq_expense_draft_idempotency_key` 위반이면 [ExpenseDraftIdempotencyKeyDuplicatedException]을 던집니다. 다른 DB 오류는 그대로 던집니다.
     * - 트랜잭션: 호출하는 쪽의 트랜잭션에 참여합니다. 제약 위반이 난 트랜잭션은 더 쓸 수 없으므로 예외를 트랜잭션 밖으로 전파해 롤백합니다.
     */
    fun saveDraft(draft: ExpenseDraft): Long

    /** 지출 임시저장본을 조회합니다. 없으면 `null`입니다. */
    fun findDraft(expenseDraftId: Long): ExpenseDraftResult?

    /** 지출 임시저장본 생성 고유키로 만든 지출 임시저장본을 조회합니다. 그 키의 지출 임시저장본이 없으면 `null`입니다. 지운 지출 임시저장본은 고유키도 함께 지워졌으므로 `null`입니다. */
    fun findDraftByIdempotencyKey(idempotencyKey: UUID): ExpenseDraftResult?

    /** [requesterTripMemberId]가 [tripId]에 저장한 지출 임시저장본이면 조회합니다. 없거나 다른 여행이나 다른 참여자의 지출 임시저장본이면 `null`입니다. */
    fun findMyDraft(
        expenseDraftId: Long,
        tripId: Long,
        requesterTripMemberId: Long,
    ): ExpenseDraftResult?

    /**
     * [requesterTripMemberId]가 [tripId]에 저장한 지출 임시저장본의 입력값 전체를 [command]로 바꾸고 마지막 임시 저장 시각을 [now]로 기록하면 `true`입니다.
     *
     * - 없거나 다른 여행이나 다른 참여자의 지출 임시저장본이면 아무것도 바꾸지 않고 `false`입니다. 여행, 저장한 참여자와 고유키는 바꾸지 않습니다.
     * - 행을 미리 잠그지 않고 조건부 UPDATE 한 번으로 실행합니다. 같은 지출 임시저장본의 수정이 겹치면 나중에 커밋한 값이 남습니다.
     * - 트랜잭션: 호출하는 쪽의 트랜잭션에 참여합니다.
     */
    fun updateMyDraft(
        expenseDraftId: Long,
        tripId: Long,
        requesterTripMemberId: Long,
        command: SaveExpenseDraftCommand,
        now: Instant,
    ): Boolean

    /**
     * [requesterTripMemberId]가 [tripId]에 저장한 지출 임시저장본을 지우면 `true`입니다. 없거나 다른 여행이나 다른 참여자의 지출 임시저장본이면 `false`입니다.
     *
     * 지출 임시저장본 삭제 요청과 `expenseDraftId`를 보낸 지출 생성이 씁니다. 조건부 DELETE 한 번으로 실행하며 트랜잭션은 호출하는 쪽이 엽니다.
     * 지출 생성은 지출 행을 넣기 전에 부릅니다. 지출 행의 외래 키 검사가 참여 정보 행을 잠근 뒤에 지출 임시저장본을 기다리면 같은 회원의 탈퇴와 교착이 납니다.
     */
    fun deleteMyDraft(
        expenseDraftId: Long,
        tripId: Long,
        requesterTripMemberId: Long,
    ): Boolean

    /** [requesterTripMemberId]가 [tripId]에 저장한 지출 임시저장본을 마지막 임시 저장 시각의 역순, 같으면 지출 임시저장본 ID의 역순으로 [offset]부터 [limit]개 조회합니다. */
    fun findMyTripDrafts(
        tripId: Long,
        requesterTripMemberId: Long,
        offset: Int,
        limit: Int,
    ): List<ExpenseDraftSummaryResult>

    /** [findMyTripDrafts]와 같은 조건에 맞는 전체 지출 임시저장본 수를 조회합니다. */
    fun countMyTripDrafts(
        tripId: Long,
        requesterTripMemberId: Long,
    ): Long

    /**
     * [memberId]가 참여 중(`MEMBER`)인 삭제되지 않은 모든 여행에 저장한 지출 임시저장본을 [offset]부터 [limit]개 조회합니다.
     *
     * 같은 여행의 지출 임시저장본이 이어지도록 여행을 만든 시각의 역순, 같으면 여행 ID의 역순으로 먼저 정렬하고,
     * 같은 여행 안에서는 마지막 임시 저장 시각의 역순, 같으면 지출 임시저장본 ID의 역순으로 정렬합니다.
     */
    fun findMemberDrafts(
        memberId: Long,
        offset: Int,
        limit: Int,
    ): List<ExpenseDraftSummaryResult>

    /** [findMemberDrafts]와 같은 조건에 맞는 전체 지출 임시저장본 수를 조회합니다. */
    fun countMemberDrafts(memberId: Long): Long

    /**
     * 여행을 나가는 회원 [leavingMemberId]가 [tripId]에 저장한 지출 임시저장본을 모두 지우고 지운 수를 반환합니다. 다른 참여자의 지출 임시저장본은 남깁니다.
     *
     * - 호출 전 검증: 여행 업무가 같은 트랜잭션에서 여행 행을 잠근 뒤, 참여 정보를 잠가 읽기 전에 부릅니다. 나갈 수 있는지는 그 뒤에 확인하며 실패하면 롤백합니다.
     *   잠금 전에 지우면 아직 커밋하지 않은 지출 임시저장본 생성이 남고, 참여 정보를 먼저 잠그면 같은 회원의 탈퇴와 잠금 순서가 엇갈립니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다. 지우기 전에 영속성 컨텍스트의 변경을 먼저 반영하고, 컨텍스트는 비우지 않습니다.
     * - 동시성: 지울 행을 지출 임시저장본 ID 오름차순으로 잠근 뒤 지웁니다.
     */
    fun deleteLeavingMemberDrafts(
        tripId: Long,
        leavingMemberId: Long,
    ): Int

    /**
     * [tripId] 여행의 모든 지출 임시저장본을 지우고 지운 수를 반환합니다.
     *
     * - 호출 전 검증: 여행 삭제가 같은 트랜잭션에서 여행 행을 잠근 뒤에 부릅니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다. 지우기 전에 영속성 컨텍스트의 변경(여행 삭제 시각)을 먼저 반영하고, 컨텍스트는 비우지 않습니다.
     * - 동시성: 지울 행을 지출 임시저장본 ID 오름차순으로 잠근 뒤 지웁니다.
     */
    fun deleteTripDrafts(tripId: Long): Int

    /**
     * 탈퇴하는 회원 [memberId]가 여러 여행에 저장한 지출 임시저장본과, 그 회원이 관리자라 함께 삭제하는 [administeredTripIds] 여행의 모든 지출 임시저장본을 지우고 지운 수를 반환합니다.
     *
     * - 호출 전 검증: 회원 탈퇴가 같은 트랜잭션에서 회원 행을 잠그고 [administeredTripIds] 여행에 삭제 시각을 기록한 뒤, 참여 정보를 탈퇴로 바꾸기 전에 부릅니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다. 지우기 전에 영속성 컨텍스트의 변경을 먼저 반영하고, 컨텍스트는 비우지 않습니다.
     * - 동시성: 두 범위를 한 쿼리로 묶어 지출 임시저장본 ID 오름차순으로 잠근 뒤 지웁니다.
     *   서로의 여행에 지출 임시저장본을 저장한 두 관리자가 동시에 탈퇴해도, 범위마다 나눠 지울 때처럼 반대 순서로 행을 잠가 교착이 나지 않습니다.
     */
    fun deleteWithdrawnMemberDrafts(
        memberId: Long,
        administeredTripIds: Collection<Long>,
    ): Int
}
