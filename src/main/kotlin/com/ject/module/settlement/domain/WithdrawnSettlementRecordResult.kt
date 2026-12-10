package com.ject.module.settlement.domain

import java.time.Instant

/** 정산 [settlementId]에 기록이 남은 탈퇴 회원의 여행 참여자 [tripMemberId]와 회원의 탈퇴 시각 [withdrawnAt]입니다. */
data class WithdrawnSettlementRecordResult(
    val settlementId: Long,
    val tripMemberId: Long,
    val withdrawnAt: Instant?,
)
