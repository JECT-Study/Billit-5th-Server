package com.ject.module.settlement.infra.persistence

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.SettlementStatementRepository
import com.ject.module.settlement.domain.Transfer
import com.ject.module.settlement.infra.persistence.jpa.TransferJpaRepository
import org.springframework.stereotype.Repository

@Repository
class SettlementStatementRepositoryAdapter(
    private val transferJpaRepository: TransferJpaRepository,
) : SettlementStatementRepository {
    /** 통화 코드를 문자열로 정렬하면 `CNY`, `EUR`, `JPY` 순이 되므로, ID 순으로 읽은 뒤 통화 선언 순으로 다시 정렬합니다. 정렬은 같은 통화 안의 ID 순서를 유지합니다. */
    override fun findTransfers(settlementId: Long): List<Transfer> =
        transferJpaRepository.findBySettlementIdOrderById(settlementId).sortedBy { ExpenseCurrency.valueOf(it.currency).ordinal }
}
