package com.ject.module.trip.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.member.domain.MemberRepository
import com.ject.module.trip.domain.LeftParticipantNamePolicy
import com.ject.module.trip.domain.TripDetailResult
import com.ject.module.trip.domain.TripMember
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import com.ject.module.trip.domain.WithdrawnParticipantNamePolicy
import com.ject.module.trip.usecase.port.ProfileImageUrlPort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant

/**
 * 여행 기본 정보와 참여자 목록을 조회합니다. 참여 중인 회원만 조회할 수 있으며 여행 종료일이 지나도 조회할 수 있습니다.
 *
 * 여행 정보, 참여자, 탈퇴 시각과 누적액을 같은 시점의 스냅샷으로 읽도록 `REPEATABLE READ` 읽기 전용 트랜잭션에서 조회합니다.
 * 탈퇴 회원의 탈퇴 시각과 참여 중인 회원의 프로필 이미지 객체 키는 회원 업무의 Repository에서, 참여자별 누적액은 지출 업무의 Repository에서 값으로 받습니다.
 * 프로필 이미지 주소는 저장소에 요청하지 않고 로컬에서 서명해 만들므로 트랜잭션 안에서 만듭니다.
 */
@Service
class GetTripDetailUseCase(
    private val tripRepository: TripRepository,
    private val memberRepository: MemberRepository,
    private val expenseRepository: ExpenseRepository,
    private val profileImageUrlPort: ProfileImageUrlPort,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404입니다.
     * 2. 요청한 회원이 이 여행에 참여 중(`MEMBER`)이 아니면 403입니다. 나간 회원도 403입니다.
     * 3. 참여자는 관리자, 로그인 참여자(참여한 순서), 비로그인 참여자(추가한 순서), 나간 회원(나간 순서), 탈퇴 회원(탈퇴한 순서) 순으로 둡니다.
     *    나간 회원은 여행방 닉네임 대신 [LeftParticipantNamePolicy]에 따라 '나간 회원 N'으로 부르고 회원 ID는 그대로 담습니다.
     *    탈퇴 회원은 회원 ID를 숨기고 [WithdrawnParticipantNamePolicy]에 따라 '탈퇴한 사용자 N'으로 부릅니다.
     * 4. 참여자별 누적액은 결제 날짜와 관계없이 이 여행의 지출에서 그 참여자가 부담한 원화 금액을 모두 더합니다. 삭제된 지출은 더하지 않으며, 나간 회원과 탈퇴 회원의 부담액도 담습니다.
     * 5. 참여 중(`MEMBER`)인 회원이 프로필 이미지를 등록했으면 1시간 동안 열 수 있는 이미지 주소를 담습니다.
     *    프로필 이미지를 등록하지 않은 회원, 비로그인 참여자, 나간 회원과 탈퇴 회원은 `null`이며, 나간 회원과 탈퇴 회원은 프로필 이미지를 등록했어도 `null`입니다.
     *    주소를 만들지 못하면 그 참여자만 `null`로 두고 조회는 실패시키지 않습니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(
        memberId: Long,
        tripId: Long,
    ): TripDetailResult {
        val trip = tripRepository.findTrip(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val tripMembers = tripRepository.findTripMembers(tripId)
        val me =
            tripMembers.firstOrNull { it.memberId == memberId && it.status == TripMemberStatus.MEMBER }
                ?: throw BusinessException(CommonErrorCode.FORBIDDEN)

        val withdrawnMemberIds = tripMembers.filter { it.status == TripMemberStatus.WITHDRAWN }.mapNotNull { it.memberId }
        val withdrawnAts = memberRepository.findWithdrawnMembers(withdrawnMemberIds).associate { it.memberId to it.withdrawnAt }
        val orderedMembers =
            tripMembers.sortedWith(
                compareBy<TripMember> { order(it) }
                    .thenBy(nullsLast()) { orderedAt(it, withdrawnAts) }
                    .thenBy { it.id },
            )
        val shareTotals =
            expenseRepository.findShareTotals(tripMembers.map { checkNotNull(it.id) }).associate { it.tripMemberId to it.krwAmount }
        val participatingMemberIds = tripMembers.filter { it.status == TripMemberStatus.MEMBER }.mapNotNull { it.memberId }
        val profileImageKeys =
            memberRepository.findActiveProfileImageKeys(participatingMemberIds).associate { it.memberId to it.profileImageKey }

        val withdrawnNames =
            WithdrawnParticipantNamePolicy.names(
                tripMembers
                    .filter { it.status == TripMemberStatus.WITHDRAWN }
                    .associate { checkNotNull(it.id) to (it.memberId?.let { memberId -> withdrawnAts[memberId] } ?: it.guestWithdrawnAt) },
            )
        val leftNames =
            LeftParticipantNamePolicy.names(
                tripMembers.map { LeftParticipantNamePolicy.Participant(checkNotNull(it.id), it.status, it.leftAt) },
            )

        val participants = mutableListOf<TripDetailResult.Participant>()
        for (tripMember in orderedMembers) {
            val isWithdrawn = tripMember.status == TripMemberStatus.WITHDRAWN
            val tripMemberId = checkNotNull(tripMember.id)
            val tripNickname =
                when (tripMember.status) {
                    TripMemberStatus.MEMBER,
                    TripMemberStatus.GUEST,
                    -> checkNotNull(tripMember.tripNickname)

                    TripMemberStatus.LEFT -> leftNames.getValue(tripMemberId)

                    TripMemberStatus.WITHDRAWN -> withdrawnNames.getValue(tripMemberId)
                }
            val profileImageKey =
                if (tripMember.status == TripMemberStatus.MEMBER) tripMember.memberId?.let { profileImageKeys[it] } else null
            val profileImageUrl = profileImageKey?.let { profileImageUrlPort.createUrl(it) }
            participants.add(
                TripDetailResult.Participant(
                    tripMemberId = tripMemberId,
                    memberId = if (isWithdrawn) null else tripMember.memberId,
                    tripNickname = tripNickname,
                    role = tripMember.role,
                    participantStatus = tripMember.status,
                    shareAmountKrw = BigDecimal.valueOf(shareTotals[tripMemberId] ?: 0L).setScale(2),
                    profileImageUrl = profileImageUrl,
                ),
            )
        }
        return TripDetailResult(
            tripId = checkNotNull(trip.id),
            name = trip.name,
            countryCode = trip.countryCode,
            customCountryName = trip.customCountryName,
            startDate = trip.startDate,
            endDate = trip.endDate,
            baseCurrency = trip.baseCurrency,
            memberCapacity = trip.memberCapacity,
            registeredMemberCount = tripMembers.count { it.status in TripMemberStatus.REGISTERED },
            status = trip.status,
            myRole = me.role,
            participants = participants,
        )
    }

    /** 참여 중인 관리자를 맨 앞에 둡니다. 나간 관리자나 탈퇴한 관리자는 상태의 순서를 따라 나간 번호와 탈퇴 번호가 각 순서와 어긋나지 않게 합니다. */
    private fun order(tripMember: TripMember): Int {
        if (tripMember.role == TripMemberRole.ADMIN && tripMember.status == TripMemberStatus.MEMBER) {
            return 0
        }
        return when (tripMember.status) {
            TripMemberStatus.MEMBER -> 1
            TripMemberStatus.GUEST -> 2
            TripMemberStatus.LEFT -> 3
            TripMemberStatus.WITHDRAWN -> 4
        }
    }

    /** 같은 순서 안에서 비교할 시각입니다. 시각이 없는 행은 같은 순서의 맨 뒤에 두고 참여자 ID로 정렬합니다. */
    private fun orderedAt(
        tripMember: TripMember,
        withdrawnAts: Map<Long, Instant>,
    ): Instant? =
        when (tripMember.status) {
            TripMemberStatus.MEMBER -> tripMember.joinedAt
            TripMemberStatus.GUEST -> tripMember.createdAt
            TripMemberStatus.LEFT -> tripMember.leftAt
            TripMemberStatus.WITHDRAWN -> tripMember.memberId?.let { withdrawnAts[it] } ?: tripMember.guestWithdrawnAt
        }
}
