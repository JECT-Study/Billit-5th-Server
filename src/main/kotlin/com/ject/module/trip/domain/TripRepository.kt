package com.ject.module.trip.domain

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

interface TripRepository {
    /**
     * 새 여행을 저장하고 여행 ID를 반환합니다.
     *
     * - 같은 여행 생성 고유키나 초대 코드의 여행이 이미 저장돼 있으면 `uq_trip_idempotency_key`, `uq_trip_invite_code` 위반으로 판단해 [TripCreationConflictException]을 던집니다. 다른 DB 오류는 그대로 던집니다.
     * - 트랜잭션: 호출하는 쪽의 트랜잭션에 참여합니다. 제약 위반이 난 트랜잭션은 더 쓸 수 없으므로 예외를 트랜잭션 밖으로 전파해 롤백합니다.
     */
    fun saveTrip(trip: Trip): Long

    /** 여행 참여자를 저장합니다. DB 오류는 그대로 던집니다. 트랜잭션은 호출하는 쪽이 엽니다. */
    fun saveTripMember(tripMember: TripMember)

    /**
     * 여행 생성 고유키로 만든 여행의 현재 정보를 조회합니다. 삭제된 여행도 반환하며, 그 키로 만든 여행이 없으면 `null`입니다.
     *
     * 영속성 컨텍스트에 남은 값이 아니라 조회 시점의 DB 값을 반환합니다.
     */
    fun findByIdempotencyKey(idempotencyKey: UUID): IdempotentTripResult?

    /**
     * 회원이 참여 중(`MEMBER`)인 삭제되지 않은 여행을 만든 시각의 역순, 같으면 여행 ID의 역순으로 [offset]부터 [limit]개 조회합니다.
     *
     * [filter]가 있으면 [today]를 기준으로 그 일정 상태의 여행만 조회하고, 필터를 적용한 결과에 페이지를 나눕니다. `null`이면 일정 상태로 제한하지 않습니다.
     */
    fun findMyTrips(
        memberId: Long,
        filter: TripScheduleStatus?,
        today: LocalDate,
        offset: Int,
        limit: Int,
    ): List<TripListItemResult>

    /** [findMyTrips]와 같은 조건에 맞는 전체 여행 수를 조회합니다. */
    fun countMyTrips(
        memberId: Long,
        filter: TripScheduleStatus?,
        today: LocalDate,
    ): Long

    /** 여행의 모든 참여자 행을 조회합니다. 나간 회원과 탈퇴 회원도 포함하며 순서는 보장하지 않습니다. */
    fun findTripMembers(tripId: Long): List<TripMember>

    /** 삭제되지 않은 여행을 조회합니다. 없거나 삭제된 여행이면 `null`입니다. */
    fun findTrip(tripId: Long): Trip?

    /** 초대 코드가 정확히 같은 여행 중 삭제되지 않은 여행을 조회합니다. 없거나 삭제된 여행이면 `null`입니다. */
    fun findTripByInviteCode(inviteCode: String): Trip?

    /**
     * [findTripByInviteCode]와 같은 여행을 조회하면서 여행 행에 쓰기 잠금을 겁니다.
     *
     * 참여자 수와 확정 여부를 확인한 뒤 참여자를 저장하는 동안 다른 참여 요청이 같은 여행을 바꾸지 못하게 합니다.
     * 트랜잭션: 호출하는 쪽의 트랜잭션이 필요하며, 잠금은 그 트랜잭션이 끝날 때 풀립니다.
     */
    fun findTripByInviteCodeForUpdate(inviteCode: String): Trip?

    /** 회원의 여행 참여 정보를 조회합니다. 나간 회원의 참여 정보도 반환하며, 참여한 적이 없으면 `null`입니다. */
    fun findTripMember(
        tripId: Long,
        memberId: Long,
    ): TripMember?

    /**
     * [findTripMember]와 같은 참여 정보를 조회하면서 그 행에 쓰기 잠금을 겁니다.
     *
     * 같은 회원의 탈퇴가 참여 정보를 먼저 바꾸면 커밋을 기다린 뒤 바뀐 상태를 읽으므로, 읽은 상태로 저장해 탈퇴를 덮어쓰지 않습니다.
     * 트랜잭션: 호출하는 쪽의 트랜잭션이 필요하며, 잠금은 그 트랜잭션이 끝날 때 풀립니다. 같은 트랜잭션에서 이 참여 정보를 먼저 읽지 않아야 새 값을 읽습니다.
     */
    fun findTripMemberForUpdate(
        tripId: Long,
        memberId: Long,
    ): TripMember?

    /** 여행에 등록된 로그인 참여자(`MEMBER`)와 비로그인 참여자(`GUEST`)의 수입니다. 나간 회원과 탈퇴 회원은 세지 않습니다. */
    fun countTripMembers(tripId: Long): Int

    /**
     * 초대 코드로 참여한 회원이나 비로그인 참여자를 저장하고 여행 참여자 ID를 반환합니다. 이미 저장한 참여자의 여행방 닉네임을 바꿀 때도 씁니다.
     *
     * - 같은 여행에 같은 여행방 닉네임이 있어 `uq_trip_member_trip_id_trip_nickname` 위반이면 [TripNicknameDuplicatedException]을 던집니다. 다른 DB 오류는 그대로 던집니다.
     * - 트랜잭션: 호출하는 쪽의 트랜잭션에 참여합니다. 제약 위반이 난 트랜잭션은 더 쓸 수 없으므로 예외를 트랜잭션 밖으로 전파해 롤백합니다.
     */
    fun saveParticipant(tripMember: TripMember): Long

    /**
     * [findTrip]과 같은 여행을 조회하면서 여행 행에 쓰기 잠금을 겁니다.
     *
     * 확정 여부와 등록 인원을 확인한 뒤 참여자 구성이나 여행을 바꾸는 동안 같은 여행의 참여, 확정과 인원 변경 요청이 끼어들지 못하게 합니다.
     * 트랜잭션: 호출하는 쪽의 트랜잭션이 필요하며, 잠금은 그 트랜잭션이 끝날 때 풀립니다.
     */
    fun findTripForUpdate(tripId: Long): Trip?

    /**
     * 여행 확정에 쓰는 [findTripForUpdate]입니다. 여행 행 잠금을 기다리는 시간에 설정한 상한을 둡니다.
     *
     * 실패: 상한 안에 잠금을 얻지 못하면 여행을 바꾸지 않고 `503 COMMON_SERVICE_UNAVAILABLE` [com.ject.global.error.BusinessException]을 던집니다. 다시 시도하지 않습니다.
     * 트랜잭션: 호출하는 쪽의 트랜잭션이 필요하며, 실패하면 그 트랜잭션은 더 쓸 수 없으므로 예외를 전파해 롤백합니다.
     */
    fun findTripForConfirmation(tripId: Long): Trip?

    /** 여행 참여자 행을 지웁니다. 비로그인 참여자 삭제에만 씁니다. 트랜잭션은 호출하는 쪽이 엽니다. */
    fun deleteTripMember(tripMember: TripMember)

    /** 삭제되지 않은 여행의 확정 상태입니다. 없거나 삭제된 여행이면 `null`입니다. 다른 업무가 여행을 확인할 때 씁니다. */
    fun findTripStatus(tripId: Long): TripStatus?

    /**
     * [findTripStatus]와 같은 여행의 확정 상태를 조회하면서 여행 행에 공유 잠금(`SELECT ... FOR SHARE`)을 겁니다. 없거나 삭제된 여행이면 `null`입니다.
     *
     * 다른 업무가 여행에 속한 기록을 만드는 동안 같은 여행의 나가기, 삭제와 관리자 탈퇴가 여행 행을 바꾸지 못하게 합니다.
     * 공유 잠금끼리는 서로 기다리지 않으므로 같은 여행의 기록 생성은 차례를 기다리지 않습니다. 여행 행을 바꾸는 요청이 먼저 잠갔으면 그 요청이 끝난 뒤의 값을 읽습니다.
     * 트랜잭션: 호출하는 쪽의 트랜잭션이 필요하며, 잠금은 그 트랜잭션이 끝날 때 풀립니다.
     */
    fun findTripStatusForShare(tripId: Long): TripStatus?

    /** 삭제되지 않은 여행의 이름입니다. 없거나 삭제된 여행이면 `null`입니다. 다른 업무가 여행 이름을 보여 줄 때 씁니다. */
    fun findTripName(tripId: Long): String?

    /** [tripIds]의 이름과 삭제 여부입니다. 삭제된 여행도 포함하며 없는 여행은 빠지고 순서는 보장하지 않습니다. 본인이 받은 기록을 보여 줄 때만 씁니다. */
    fun findTripNames(tripIds: Collection<Long>): List<TripNameResult>

    /**
     * [memberId]가 참여자로 남아 있는 모든 여행을 조회합니다. 나간 여행과 삭제된 여행도 포함하며 순서는 보장하지 않습니다.
     *
     * 여행 접근 권한과 관계없이 본인의 기록을 보여 줄 때만 씁니다. 여행 접근 판단에는 쓰지 않습니다.
     */
    fun findMemberTrips(memberId: Long): List<MemberTripResult>

    /** 여행의 모든 참여자를 값으로 조회합니다. 나간 회원과 탈퇴 회원도 포함하며 순서는 보장하지 않습니다. 다른 업무가 참여 여부를 판단할 때 씁니다. */
    fun findParticipants(tripId: Long): List<TripParticipantResult>

    /** [memberId]가 관리자인 삭제되지 않은 여행의 ID입니다. 행을 잠그지 않으며 순서는 보장하지 않습니다. 회원 탈퇴가 삭제할 여행을 찾을 때 씁니다. */
    fun findAdministeredTripIds(memberId: Long): List<Long>

    /**
     * [tripIds] 중 삭제되지 않은 여행에 삭제 시각과 수정 시각을 [now]로 기록하고 바꾼 여행 수를 반환합니다. 빈 목록이면 조회하지 않습니다.
     *
     * 관리자 탈퇴에만 씁니다. 지출과 정산 기록이 남아 있어도 삭제하며, 여행 행을 잠근 참여 요청은 이 변경이 커밋된 뒤 여행을 찾지 못합니다.
     * 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다. 실행 뒤 영속성 컨텍스트를 비웁니다.
     */
    fun deleteTrips(
        tripIds: Collection<Long>,
        now: Instant,
    ): Int

    /**
     * 탈퇴하는 회원의 참여 중(`MEMBER`)이거나 나간(`LEFT`) 참여 정보를 모두 탈퇴(`WITHDRAWN`)로 바꾸고 여행방 닉네임을 비웁니다. 회원 ID는 남깁니다.
     * 나간 시각도 남겨, 뒤에 나간 회원의 '나간 회원 N' 번호가 바뀌지 않게 합니다([LeftParticipantNamePolicy]).
     *
     * - 호출 전 검증: 호출하는 쪽이 같은 트랜잭션에서 회원을 탈퇴로 바꿉니다. 회원이 관리자인 여행도 참여 정보만 바꿉니다.
     * - 반환값: 바꾼 참여 정보 수입니다. DB 오류는 그대로 던집니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다.
     */
    fun withdrawMember(
        memberId: Long,
        withdrawnAt: Instant,
    ): Int

    /**
     * [tripIds] 여행의 비로그인 참여자(`GUEST`)를 탈퇴(`WITHDRAWN`)로 바꾸고 여행방 닉네임을 비운 뒤 바꾼 참여 정보 수를 반환합니다. 빈 목록이면 조회하지 않습니다.
     *
     * 관리자 탈퇴로 삭제한 여행에만 씁니다. 정산서와 알림은 이 참여자를 탈퇴 회원처럼 '탈퇴한 사용자 N'으로 부릅니다.
     * 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다.
     */
    fun withdrawGuests(
        tripIds: Collection<Long>,
        withdrawnAt: Instant,
    ): Int

    /** 지출 업무가 탈퇴 회원이 결제한 지출을 지운 여행에 처음 지운 시각을 [now]로 남깁니다. 이미 남긴 시각은 바꾸지 않습니다. 트랜잭션은 호출하는 쪽이 엽니다. */
    fun recordRecordsDeleted(
        tripId: Long,
        now: Instant,
    )
}
