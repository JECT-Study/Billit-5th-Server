package com.ject.module.settlement.domain

interface SettlementRepository {
    /** 정산을 저장하고 정산 ID를 반환합니다. DB 오류는 그대로 던집니다. 트랜잭션은 호출하는 쪽이 엽니다. */
    fun saveSettlement(settlement: Settlement): Long

    /** 정산을 조회합니다. 논리 삭제한 정산도 반환하며, 없으면 `null`입니다. */
    fun findSettlement(settlementId: Long): Settlement?
}
