package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatementRepository
import com.ject.module.settlement.domain.SettlementStatementResult
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.implement.SettlementStatementReader
import com.ject.module.trip.domain.LeftTripNamePolicy
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** 회원 본인의 정산서를 조회합니다. 여행 접근 권한과 별개이므로 나간 여행과 삭제된 여행의 정산서도 조회합니다. */
@Service
class GetMySettlementStatementUseCase(
    private val tripRepository: TripRepository,
    private val settlementRepository: SettlementRepository,
    private val settlementStatementRepository: SettlementStatementRepository,
    private val settlementStatementReader: SettlementStatementReader,
) {
    /**
     * 1. 정산이 없거나, 논리 삭제됐거나, 발행 전 준비(`DRAFT`)이면 404입니다.
     * 2. 요청한 회원이 그 여행의 참여자가 아니거나, 포함 지출의 결제자도 부담자도 아니면 404입니다. 있는 정산인지 알 수 없도록 403을 쓰지 않습니다.
     * 3. 요청자가 나갔거나 삭제된 여행이면 여행 이름은 내 정산 목록과 같은 '나간 여행방 N'이나 '삭제된 여행방 N'입니다([LeftTripNamePolicy]).
     *
     * 정산, 포함 지출, 송금 관계와 참여자를 같은 시점으로 읽도록 `REPEATABLE READ` 읽기 전용 트랜잭션에서 조회하며 행을 잠그지 않습니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(
        memberId: Long,
        settlementId: Long,
    ): SettlementStatementResult {
        val settlement = settlementRepository.findSettlement(settlementId)
        if (settlement == null || settlement.isDeleted() || settlement.status == SettlementStatus.DRAFT) {
            throw BusinessException(CommonErrorCode.NOT_FOUND)
        }
        val memberTrips = tripRepository.findMemberTrips(memberId)
        val trip =
            memberTrips.firstOrNull { it.tripId == settlement.tripId }
                ?: throw BusinessException(CommonErrorCode.NOT_FOUND)

        val firstIssuedAt =
            settlementStatementRepository
                .findFirstIssuedSettlements(LeftTripNamePolicy.closedTripMemberIds(memberTrips))
                .associate { it.tripId to it.issuedAt }

        return settlementStatementReader.read(
            settlement,
            LeftTripNamePolicy.names(memberTrips, firstIssuedAt).getValue(trip.tripId),
            tripRepository.findParticipants(settlement.tripId),
            trip.tripMemberId,
        ) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
    }
}
