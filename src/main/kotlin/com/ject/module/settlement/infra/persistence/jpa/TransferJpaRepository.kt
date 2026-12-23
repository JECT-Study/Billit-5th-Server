package com.ject.module.settlement.infra.persistence.jpa

import com.ject.module.settlement.domain.IncompleteTransferCountResult
import com.ject.module.settlement.domain.SettlementSendTotalResult
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.Transfer
import com.ject.module.trip.domain.TripMemberStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface TransferJpaRepository : JpaRepository<Transfer, Long> {
    /** 벌크 UPDATE는 Auditing을 거치지 않으므로 수정 시각도 이 쿼리에서 바꿉니다. */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Transfer t SET t.receivedAt = :now, t.updatedAt = :now WHERE t.id = :id AND t.receivedAt IS NULL")
    fun recordReceipt(
        @Param("id") id: Long,
        @Param("now") now: Instant,
    ): Int

    @Query("SELECT t.receiverTripMemberId FROM Transfer t WHERE t.settlementId = :settlementId AND t.receivedAt IS NULL")
    fun findUnreceivedReceiverIds(
        @Param("settlementId") settlementId: Long,
    ): List<Long>

    @Query(
        """
        SELECT new com.ject.module.settlement.domain.IncompleteTransferCountResult(t.tripId, COUNT(t))
        FROM Transfer t
        JOIN Settlement s ON s.id = t.settlementId
        WHERE s.status = :status AND s.deletedAt IS NULL AND t.receivedAt IS NULL
          AND (t.senderTripMemberId IN :tripMemberIds OR t.receiverTripMemberId IN :tripMemberIds)
        GROUP BY t.tripId
        """,
    )
    fun countIncompleteTransfers(
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
        @Param("status") status: SettlementStatus,
    ): List<IncompleteTransferCountResult>

    fun existsBySettlementIdAndReceivedAtIsNotNull(settlementId: Long): Boolean

    fun findBySettlementIdOrderById(settlementId: Long): List<Transfer>

    @Query(
        """
        SELECT new com.ject.module.settlement.domain.SettlementSendTotalResult(t.settlementId, t.currency, SUM(t.amount))
        FROM Transfer t
        WHERE t.settlementId IN :settlementIds AND t.senderTripMemberId IN :senderTripMemberIds
        GROUP BY t.settlementId, t.currency
        """,
    )
    fun findSendTotals(
        @Param("settlementIds") settlementIds: Collection<Long>,
        @Param("senderTripMemberIds") senderTripMemberIds: Collection<Long>,
    ): List<SettlementSendTotalResult>

    @Modifying(clearAutomatically = true)
    @Query(
        "DELETE FROM Transfer t WHERE t.settlementId IN :settlementIds " +
            "AND (t.senderTripMemberId IN :tripMemberIds OR t.receiverTripMemberId IN :tripMemberIds)",
    )
    fun deleteByParticipants(
        @Param("settlementIds") settlementIds: Collection<Long>,
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
    ): Int

    /** [deleteBetweenWithdrawn]이 지울 송금 관계가 있는 정산 ID를 같은 조건으로 조회합니다. */
    @Query(
        """
        SELECT DISTINCT t.settlementId FROM Transfer t
        WHERE t.settlementId IN (SELECT s.id FROM Settlement s WHERE s.status = :inProgressStatus AND s.deletedAt IS NULL)
          AND (
              (t.senderTripMemberId IN :tripMemberIds
                  AND t.receiverTripMemberId IN (SELECT tm.id FROM TripMember tm WHERE tm.status = :withdrawnStatus))
              OR (t.receiverTripMemberId IN :tripMemberIds
                  AND t.senderTripMemberId IN (SELECT tm.id FROM TripMember tm WHERE tm.status = :withdrawnStatus))
          )
        """,
    )
    fun findSettlementIdsBetweenWithdrawn(
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
        @Param("inProgressStatus") inProgressStatus: SettlementStatus,
        @Param("withdrawnStatus") withdrawnStatus: TripMemberStatus,
    ): List<Long>

    @Modifying(clearAutomatically = true)
    @Query(
        """
        DELETE FROM Transfer t
        WHERE t.settlementId IN (SELECT s.id FROM Settlement s WHERE s.status = :inProgressStatus AND s.deletedAt IS NULL)
          AND (
              (t.senderTripMemberId IN :tripMemberIds
                  AND t.receiverTripMemberId IN (SELECT tm.id FROM TripMember tm WHERE tm.status = :withdrawnStatus))
              OR (t.receiverTripMemberId IN :tripMemberIds
                  AND t.senderTripMemberId IN (SELECT tm.id FROM TripMember tm WHERE tm.status = :withdrawnStatus))
          )
        """,
    )
    fun deleteBetweenWithdrawn(
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
        @Param("inProgressStatus") inProgressStatus: SettlementStatus,
        @Param("withdrawnStatus") withdrawnStatus: TripMemberStatus,
    ): Int
}
