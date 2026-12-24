package com.ject.module.member.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.member.domain.MemberRepository
import com.ject.module.member.domain.WithdrawalPreviewResult
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatementRepository
import com.ject.module.trip.domain.LeftTripNamePolicy
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/**
 * 탈퇴 전 미완료 송금 관계의 건수를 여행별로 조회하고, 관리자 탈퇴로 다른 참여자도 접근하지 못하게 되는 여행을 조회합니다.
 * 회원이 나갔거나 삭제된 여행의 이름은 내 정산 목록과 같게 [LeftTripNamePolicy]로 정합니다.
 * 가입을 마친 회원만 조회할 수 있고, 그 밖이면 401입니다. 회원 탈퇴는 이 결과를 쓰지 않고 정산 상태를 다시 읽습니다.
 */
@Service
class GetWithdrawalPreviewUseCase(
    private val memberRepository: MemberRepository,
    private val tripRepository: TripRepository,
    private val settlementRepository: SettlementRepository,
    private val settlementStatementRepository: SettlementStatementRepository,
) {
    /** 여행 목록과 건수가 같은 시점의 데이터를 보도록 `REPEATABLE READ` 읽기 전용 트랜잭션 하나로 조회합니다. 두 목록 모두 여행 ID 오름차순입니다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(memberId: Long): WithdrawalPreviewResult {
        memberRepository.findActiveProfile(memberId) ?: throw BusinessException(CommonErrorCode.UNAUTHORIZED)

        val trips = tripRepository.findMemberTrips(memberId)
        val counts = settlementRepository.countIncompleteTransfers(trips.map { it.tripMemberId }).associate { it.tripId to it.count }
        val tripNames =
            LeftTripNamePolicy.names(
                trips,
                settlementStatementRepository
                    .findFirstIssuedSettlements(LeftTripNamePolicy.closedTripMemberIds(trips))
                    .associate { it.tripId to it.issuedAt },
            )

        return WithdrawalPreviewResult(
            incompleteTrips =
                trips
                    .filter { it.tripId in counts }
                    .sortedBy { it.tripId }
                    .map { WithdrawalPreviewResult.IncompleteTrip(it.tripId, tripNames.getValue(it.tripId), counts.getValue(it.tripId)) },
            affectedCreatedTripIds = tripRepository.findAdministeredTripIds(memberId).sorted(),
        )
    }
}
