package com.ject.module.settlement.domain

interface SettlementRepository {
    /** 정산을 저장하고 정산 ID를 반환합니다. DB 오류는 그대로 던집니다. 트랜잭션은 호출하는 쪽이 엽니다. */
    fun saveSettlement(settlement: Settlement): Long
}
