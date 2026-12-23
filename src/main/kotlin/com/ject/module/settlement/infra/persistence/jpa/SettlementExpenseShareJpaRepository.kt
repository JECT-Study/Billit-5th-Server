package com.ject.module.settlement.infra.persistence.jpa

import com.ject.module.settlement.domain.SettlementExpenseShare
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface SettlementExpenseShareJpaRepository : JpaRepository<SettlementExpenseShare, Long> {
    @Query(
        """
        SELECT s
        FROM SettlementExpenseShare s
        JOIN SettlementExpense se ON se.id = s.settlementExpenseId
        WHERE se.settlementId = :settlementId
        ORDER BY s.settlementExpenseId, s.tripMemberId
        """,
    )
    fun findAllBySettlementId(
        @Param("settlementId") settlementId: Long,
    ): List<SettlementExpenseShare>

    /** [tripMemberIds]의 부담액을 결제자와 관계없이 지웁니다. */
    @Modifying(clearAutomatically = true)
    @Query(
        """
        DELETE FROM SettlementExpenseShare sh
        WHERE sh.tripMemberId IN :tripMemberIds
          AND sh.settlementExpenseId IN (SELECT se.id FROM SettlementExpense se WHERE se.settlementId IN :settlementIds)
        """,
    )
    fun deleteByParticipants(
        @Param("settlementIds") settlementIds: Collection<Long>,
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
    ): Int

    /** [tripMemberIds]가 결제한 포함 지출의 모든 부담액을 지웁니다. 포함 지출보다 먼저 지웁니다. */
    @Modifying(clearAutomatically = true)
    @Query(
        """
        DELETE FROM SettlementExpenseShare sh
        WHERE sh.settlementExpenseId IN (
            SELECT se.id FROM SettlementExpense se
            WHERE se.settlementId IN :settlementIds AND se.payerTripMemberId IN :tripMemberIds
        )
        """,
    )
    fun deleteByPayers(
        @Param("settlementIds") settlementIds: Collection<Long>,
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
    ): Int
}
