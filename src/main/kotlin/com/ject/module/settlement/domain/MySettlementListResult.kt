package com.ject.module.settlement.domain

import java.time.LocalDate

/** 본인이 포함된 정산 목록의 한 페이지입니다. [totalElements]는 필터 조건에 맞는 전체 정산 수입니다. */
data class MySettlementListResult(
    val items: List<Item>,
    val totalElements: Long,
    val hasNext: Boolean,
) {
    /** [tripMemberId]는 요청자의 그 여행 참여자 ID이고, [summary]의 내 송금 총액도 이 참여자의 값입니다. */
    data class Item(
        val summary: SettlementListResult.Item,
        val tripName: String,
        val tripStartDate: LocalDate,
        val tripEndDate: LocalDate,
        val tripMemberId: Long,
    )
}
