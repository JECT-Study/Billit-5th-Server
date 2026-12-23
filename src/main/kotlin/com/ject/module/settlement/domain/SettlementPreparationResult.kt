package com.ject.module.settlement.domain

import java.time.Duration
import java.time.Instant
import java.util.UUID

/** 새로 시작한 정산 준비입니다. [lockToken]은 같은 정산 준비의 조회, 연장, 취소와 확정 요청에 씁니다. [expenseIds]는 지출 ID 오름차순입니다. */
data class SettlementPreparationResult(
    val settlementId: Long,
    val expenseIds: List<Long>,
    val lockToken: UUID,
    val expiresAt: Instant,
) {
    companion object {
        /** 준비 잠금은 시작 시각에서 이만큼 뒤(초 단위로 내림)에 만료됩니다. */
        val DURATION: Duration = Duration.ofMinutes(10)

        /** 한 번의 정산 준비에 넣을 수 있는 최대 지출 수입니다. 중복을 없앤 뒤의 수로 셉니다. */
        const val MAX_EXPENSE_COUNT = 512
    }
}
