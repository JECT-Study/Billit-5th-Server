package com.ject.module.settlement.usecase

import com.ject.module.settlement.domain.MySettlementListResult
import com.ject.module.settlement.domain.SettlementStatementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.implement.SettlementSummaryReader
import com.ject.module.trip.domain.LeftTripNamePolicy
import com.ject.module.trip.domain.TripRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** 회원 본인이 포함된 발행 정산을 여행에 관계없이 페이지 단위로 조회합니다. */
@Service
class ListMySettlementsUseCase(
    private val tripRepository: TripRepository,
    private val settlementStatementRepository: SettlementStatementRepository,
    private val settlementSummaryReader: SettlementSummaryReader,
) {
    /**
     * 1. 포함 지출의 결제자나 부담자인 발행 정산만 조회합니다. 여행 관리자에게도 본인이 포함되지 않은 정산은 담지 않으며, 잔액이 0이어도 담습니다.
     * 2. 여행을 나갔거나 여행이 삭제됐어도 조회합니다. 여행 접근 권한을 확인하지 않습니다.
     * 3. 발행 시각의 역순, 같으면 정산 ID의 역순이며 [status]가 있으면 그 정산 상태로 거릅니다.
     * 4. [tripId]가 있으면 그 여행에서 본인이 포함된 정산만 조회합니다. 본인이 참여한 적 없거나 없는 여행이면 빈 결과입니다.
     * 5. 내 송금 총액은 확정할 때 저장한 요청자의 잔액 중 보낼 금액입니다. 수령 확인한 송금도 포함하며, 탈퇴 회원의 송금 관계를 지워도 바뀌지 않습니다.
     * 6. 요청자가 나갔거나 삭제된 여행의 이름은 [LeftTripNamePolicy]에 따라 '나간 여행방 N'이나 '삭제된 여행방 N'입니다. 번호는 [tripId]와 [status] 필터와 관계없이 요청자가 참여한 여행 전체로 셉니다.
     *
     * 전체 건수, 페이지 항목과 금액이 같은 시점의 데이터를 보도록 `REPEATABLE READ` 읽기 전용 트랜잭션 하나로 조회합니다.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(
        memberId: Long,
        status: SettlementStatus?,
        page: Int,
        size: Int,
        tripId: Long? = null,
    ): MySettlementListResult {
        val memberTrips = tripRepository.findMemberTrips(memberId)
        val tripNames =
            LeftTripNamePolicy.names(
                memberTrips,
                settlementStatementRepository
                    .findFirstIssuedSettlements(LeftTripNamePolicy.closedTripMemberIds(memberTrips))
                    .associate { it.tripId to it.issuedAt },
            )
        val trips =
            memberTrips
                .filter { tripId == null || it.tripId == tripId }
                .associateBy { it.tripId }
        val tripMemberIds = trips.values.map { it.tripMemberId }

        val offset = page.toLong() * size
        val totalElements = settlementStatementRepository.countSettlementsIncluding(tripMemberIds, status)
        // 조회 시작 위치가 전체 건수 이상이거나 JPA가 받는 Int 범위를 넘으면 꺼낼 정산이 없으므로 조회하지 않습니다.
        val settlements =
            if (offset >= totalElements || offset > Int.MAX_VALUE) {
                emptyList()
            } else {
                settlementStatementRepository.findSettlementsIncluding(tripMemberIds, status, offset.toInt(), size)
            }

        return MySettlementListResult(
            items =
                settlementSummaryReader.read(settlements, tripMemberIds).map {
                    val trip = trips.getValue(it.tripId)
                    MySettlementListResult.Item(
                        summary = it,
                        tripName = tripNames.getValue(it.tripId),
                        tripStartDate = trip.startDate,
                        tripEndDate = trip.endDate,
                        tripMemberId = trip.tripMemberId,
                    )
                },
            totalElements = totalElements,
            hasNext = offset + size < totalElements,
        )
    }
}
