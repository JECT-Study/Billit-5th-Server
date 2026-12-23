package com.ject.module.settlement.domain

import java.time.Instant

/**
 * 진행 중인 정산 준비입니다. [expenseIds]는 지출 ID 오름차순입니다. 잠금 토큰은 담지 않습니다.
 *
 * [settlementMethod]는 마지막 미리보기에서 고른 정산 방식이며, 아직 미리보기를 하지 않았으면 `null`입니다.
 */
data class SettlementPreparationViewResult(
    val settlementId: Long,
    val expenseIds: List<Long>,
    val settlementMethod: SettlementMethod?,
    val expiresAt: Instant,
)
