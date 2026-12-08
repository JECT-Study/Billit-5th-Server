package com.ject.module.settlement.domain

/**
 * 발행한 정산의 송금 관계를 조회합니다. 발행 정산 상세와 정산서 조회가 씁니다.
 *
 * 행을 잠그지 않습니다. 여러 조회가 같은 시점을 보려면 호출하는 쪽이 `REPEATABLE READ` 트랜잭션에서 부릅니다.
 */
interface SettlementStatementRepository {
    /** [settlementId]의 정산에 저장한 송금 관계를 통화 순(`KRW`, `JPY`, `USD`, `EUR`, `CNY`), 같으면 송금 관계 ID 오름차순으로 조회합니다. */
    fun findTransfers(settlementId: Long): List<Transfer>
}
