package com.ject.module.settlement.domain

/**
 * 발행한 정산의 목록, 포함 지출 스냅샷, 송금 관계와 송금 합계를 조회합니다. 정산 목록, 발행 정산 상세와 정산서 조회가 씁니다.
 *
 * 행을 잠그지 않습니다. 여러 조회가 같은 시점을 보려면 호출하는 쪽이 `REPEATABLE READ` 트랜잭션에서 부릅니다.
 */
interface SettlementStatementRepository {
    /**
     * [tripId]의 발행한 정산을 발행 시각의 역순, 같으면 정산 ID의 역순으로 [offset]부터 [limit]개 조회합니다.
     *
     * 발행한 정산은 논리 삭제하지 않았고 `DRAFT`가 아닌 정산입니다. [status]가 있으면 그 상태의 정산만 조회하며, `DRAFT`를 넘기면 결과가 없습니다.
     */
    fun findPublishedSettlements(
        tripId: Long,
        status: SettlementStatus?,
        offset: Int,
        limit: Int,
    ): List<Settlement>

    /** [findPublishedSettlements]와 같은 조건에 맞는 전체 정산 수를 조회합니다. */
    fun countPublishedSettlements(
        tripId: Long,
        status: SettlementStatus?,
    ): Long

    /** [settlementId]의 정산에 저장한 송금 관계를 통화 순(`KRW`, `JPY`, `USD`, `EUR`, `CNY`), 같으면 송금 관계 ID 오름차순으로 조회합니다. */
    fun findTransfers(settlementId: Long): List<Transfer>

    /**
     * [settlementIds]의 정산마다 송금인이 [senderTripMemberIds] 중 하나인 송금 관계의 금액을 통화별로 더합니다. 수령 확인 여부와 관계없이 더합니다.
     *
     * 더할 송금 관계가 없는 정산과 통화는 결과에 없으며 순서는 보장하지 않습니다. 둘 중 하나가 빈 목록이면 조회하지 않습니다.
     */
    fun findSendTotals(
        settlementIds: Collection<Long>,
        senderTripMemberIds: Collection<Long>,
    ): List<SettlementSendTotalResult>

    /**
     * [settlementId]의 정산에 저장한 포함 지출과 부담액 스냅샷을 결제 날짜 오름차순, 같으면 지출 ID 순으로 조회합니다.
     *
     * 지출 원본을 읽지 않으므로 원본을 수정하거나 삭제해도 결과가 같습니다.
     */
    fun findIncludedExpenses(settlementId: Long): List<IncludedExpenseResult>

    /**
     * [settlementIds]의 정산마다 포함 지출 스냅샷의 건수와 합계를 결제 통화별로 조회합니다.
     *
     * 순서는 보장하지 않으며, [settlementIds]가 빈 목록이면 조회하지 않습니다.
     */
    fun findIncludedExpenseTotals(settlementIds: Collection<Long>): List<IncludedExpenseTotalResult>

    /**
     * [tripMemberIds] 중 하나가 포함 지출의 결제자이거나 부담자인 발행한 정산을 발행 시각의 역순, 같으면 정산 ID의 역순으로 [offset]부터 [limit]개 조회합니다.
     *
     * 여행의 삭제 여부와 참여 상태로 거르지 않습니다. [status]가 있으면 그 상태의 정산만 조회하며 `DRAFT`를 넘기면 결과가 없습니다.
     * [offset]은 [limit]의 배수여야 합니다. [tripMemberIds]가 빈 목록이면 조회하지 않습니다.
     */
    fun findSettlementsIncluding(
        tripMemberIds: Collection<Long>,
        status: SettlementStatus?,
        offset: Int,
        limit: Int,
    ): List<Settlement>

    /** [findSettlementsIncluding]과 같은 조건에 맞는 전체 정산 수를 조회합니다. */
    fun countSettlementsIncluding(
        tripMemberIds: Collection<Long>,
        status: SettlementStatus?,
    ): Long

    /**
     * [tripMemberIds] 중 하나가 포함 지출의 결제자이거나 부담자인 발행한 정산의 첫 발행 시각을 여행별로 조회합니다.
     *
     * [findSettlementsIncluding]과 같이 취소한 정산도 세며 여행의 삭제 여부와 참여 상태로 거르지 않습니다. 순서는 보장하지 않으며, [tripMemberIds]가 빈 목록이면 조회하지 않습니다.
     */
    fun findFirstIssuedSettlements(tripMemberIds: Collection<Long>): List<FirstIssuedSettlementResult>
}
