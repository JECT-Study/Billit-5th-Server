package com.ject.module.settlement.domain

import java.time.Instant

/** 여행 [tripId]에서 회원이 포함된 발행 정산 중 가장 먼저 발행한 정산의 발행 시각 [issuedAt]입니다. */
data class FirstIssuedSettlementResult(
    val tripId: Long,
    val issuedAt: Instant,
)
