package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatementResult
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.implement.SettlementStatementReader
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/**
 * 발행한 정산에서 여행 참여자 한 명의 정산서를 조회합니다. 비로그인 참여자의 정산서도 조회할 수 있습니다.
 *
 * 개인 정산서는 저장하지 않으므로 포함 지출 스냅샷으로 잔액을 다시 계산하고, 송금 관계는 저장한 값을 읽습니다.
 */
@Service
class GetSettlementStatementUseCase(
    private val tripRepository: TripRepository,
    private val settlementRepository: SettlementRepository,
    private val settlementStatementReader: SettlementStatementReader,
) {
    /**
     * 1. 여행이 없거나 삭제됐으면 404, 요청한 회원이 이 여행에 참여 중(`MEMBER`)이 아니면 403입니다.
     * 2. 정산이 없거나, 이 여행의 정산이 아니거나, 논리 삭제됐거나, 발행 전 준비(`DRAFT`)이면 404입니다.
     * 3. [tripMemberId]가 이 여행의 참여자가 아니거나 탈퇴 회원이면 404입니다. 탈퇴 회원의 정산서는 다른 참여자에게 보여 주지 않습니다.
     * 4. [SettlementStatementReader]가 정산서를 만들며, 그 참여자가 포함 지출의 결제자도 부담자도 아니면 404입니다.
     *
     * 정산, 포함 지출, 송금 관계와 참여자를 같은 시점으로 읽도록 `REPEATABLE READ` 읽기 전용 트랜잭션에서 조회하며 행을 잠그지 않습니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(
        memberId: Long,
        tripId: Long,
        settlementId: Long,
        tripMemberId: Long,
    ): SettlementStatementResult {
        val tripName = tripRepository.findTripName(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        val participants = tripRepository.findParticipants(tripId)
        if (participants.none { it.memberId == memberId && it.status == TripMemberStatus.MEMBER }) {
            throw BusinessException(CommonErrorCode.FORBIDDEN)
        }
        val settlement = settlementRepository.findSettlement(settlementId)
        if (settlement == null || settlement.tripId != tripId || settlement.isDeleted() || settlement.status == SettlementStatus.DRAFT) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        val target = participants.firstOrNull { it.tripMemberId == tripMemberId }
        if (target == null || target.status == TripMemberStatus.WITHDRAWN) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        return settlementStatementReader.read(settlement, tripName, participants, tripMemberId)
            ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
    }
}
