package com.ject.module.settlement.implement

import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripParticipantResult
import org.springframework.stereotype.Component
import java.time.Instant

/** 확인할 수 있는 송금이 남지 않은 정산중 정산을 완료하고 탈퇴 회원의 기록을 바로 지웁니다. 수령 확인과 탈퇴 회원 정산 기록 삭제가 함께 씁니다. */
@Component
class SettlementCompleter(
    private val settlementRepository: SettlementRepository,
) {
    /**
     * 수령을 확인하지 않은 송금 중 수령인이 참여 중인 회원(`MEMBER`)인 송금이 남지 않으면 정산을 `COMPLETED`로 바꾸고 `true`를 반환합니다.
     * 수령인이 나갔거나 탈퇴한 미확인 송금은 확인할 수 없으므로 완료 판단에서 뺍니다. 송금인의 상태는 보지 않습니다.
     *
     * 완료하면 [participants] 중 탈퇴(`WITHDRAWN`) 참여자의 송금 관계, 부담액과 정산 결과를 [SettlementRepository.deleteWithdrawnMemberRecords]로 지웁니다.
     * 탈퇴 참여자가 결제한 포함 지출은 탈퇴일로부터 90일 동안 남깁니다.
     * 호출하는 쪽이 같은 트랜잭션에서 [SettlementRepository.findSettlementForUpdate]로 정산중 정산 행을 잠근 뒤에만 부릅니다.
     */
    fun completeIfSettled(
        settlementId: Long,
        participants: List<TripParticipantResult>,
        now: Instant,
    ): Boolean {
        val statuses = participants.associate { it.tripMemberId to it.status }
        if (settlementRepository.findUnreceivedReceiverIds(settlementId).any { statuses[it] == TripMemberStatus.MEMBER }) {
            return false
        }
        settlementRepository.completeSettlement(settlementId, now)
        val withdrawnIds = participants.filter { it.status == TripMemberStatus.WITHDRAWN }.map { it.tripMemberId }
        if (withdrawnIds.isNotEmpty()) {
            settlementRepository.deleteWithdrawnMemberRecords(settlementId, withdrawnIds, now)
        }
        return true
    }
}
