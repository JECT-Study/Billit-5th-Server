package com.ject.module.settlement.presentation.request

import com.ject.module.settlement.domain.SettlementStatus
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min

/**
 * 내 정산 목록 조회 요청입니다. [status]는 정산 상태 필터이며, 생략하면 발행한 정산을 모두 조회합니다. `DRAFT`는 받지 않습니다.
 * [tripId]는 여행 필터이며, 생략하면 여행을 가리지 않습니다.
 */
data class ListMySettlementsRequest(
    @field:Min(0)
    val page: Int = 0,
    @field:Min(1)
    @field:Max(100)
    val size: Int = 20,
    val status: SettlementStatus? = null,
    val tripId: Long? = null,
)
