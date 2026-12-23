package com.ject.module.settlement.infra.persistence.jpa

import com.ject.module.settlement.domain.FirstIssuedSettlementResult
import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.WithdrawnSettlementRecordResult
import com.ject.module.trip.domain.TripMemberStatus
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface SettlementJpaRepository : JpaRepository<Settlement, Long> {
    /** 같은 정산 행을 `SELECT ... FOR UPDATE` 계열 잠금으로 조회합니다. 논리 삭제한 정산도 조회합니다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Settlement s WHERE s.id = :id")
    fun findByIdForUpdate(
        @Param("id") id: Long,
    ): Settlement?

    @Query(
        """
        SELECT s.id FROM Settlement s
        WHERE s.tripId = :tripId AND s.status = :status AND s.deletedAt IS NULL AND s.preparationLockExpiresAt <= :now
        ORDER BY s.id
        """,
    )
    fun findExpiredPreparationIds(
        @Param("tripId") tripId: Long,
        @Param("status") status: SettlementStatus,
        @Param("now") now: Instant,
    ): List<Long>

    @Modifying(clearAutomatically = true)
    @Query("UPDATE Settlement s SET s.preparationLockExpiresAt = :expiresAt WHERE s.id = :id")
    fun updatePreparationLockExpiresAt(
        @Param("id") id: Long,
        @Param("expiresAt") expiresAt: Instant,
    ): Int

    /** 벌크 UPDATE는 Auditing을 거치지 않으므로 수정 시각도 이 쿼리에서 바꿉니다. */
    @Modifying(clearAutomatically = true)
    @Query(
        "UPDATE Settlement s SET s.settlementMethod = :settlementMethod, s.settlementCurrency = :settlementCurrency, s.updatedAt = :now " +
            "WHERE s.id = :id AND s.deletedAt IS NULL AND s.status = :status",
    )
    fun updateSettlementMethod(
        @Param("id") id: Long,
        @Param("settlementMethod") settlementMethod: SettlementMethod,
        @Param("settlementCurrency") settlementCurrency: String?,
        @Param("now") now: Instant,
        @Param("status") status: SettlementStatus,
    ): Int

    /** 벌크 UPDATE는 Auditing을 거치지 않으므로 수정 시각도 이 쿼리에서 바꿉니다. */
    @Modifying(clearAutomatically = true)
    @Query(
        "UPDATE Settlement s SET s.deletedAt = :now, s.updatedAt = :now " +
            "WHERE s.id = :id AND s.deletedAt IS NULL AND s.status = :status",
    )
    fun deletePreparation(
        @Param("id") id: Long,
        @Param("now") now: Instant,
        @Param("status") status: SettlementStatus,
    ): Int

    /** 벌크 UPDATE는 Auditing을 거치지 않으므로 수정 시각도 이 쿼리에서 바꿉니다. */
    @Modifying(clearAutomatically = true)
    @Query(
        "UPDATE Settlement s " +
            "SET s.status = :status, s.createdAt = :now, s.updatedAt = :now, s.preparationLockExpiresAt = NULL " +
            "WHERE s.id = :id AND s.deletedAt IS NULL AND s.status = :draftStatus",
    )
    fun publish(
        @Param("id") id: Long,
        @Param("status") status: SettlementStatus,
        @Param("now") now: Instant,
        @Param("draftStatus") draftStatus: SettlementStatus,
    ): Int

    /** 벌크 UPDATE는 Auditing을 거치지 않으므로 수정 시각도 이 쿼리에서 바꿉니다. */
    @Modifying(clearAutomatically = true)
    @Query(
        "UPDATE Settlement s SET s.status = :status, s.updatedAt = :now " +
            "WHERE s.id = :id AND s.deletedAt IS NULL AND s.status = :inProgressStatus",
    )
    fun complete(
        @Param("id") id: Long,
        @Param("now") now: Instant,
        @Param("status") status: SettlementStatus,
        @Param("inProgressStatus") inProgressStatus: SettlementStatus,
    ): Int

    /** 벌크 UPDATE는 Auditing을 거치지 않으므로 수정 시각도 이 쿼리에서 바꿉니다. */
    @Modifying(clearAutomatically = true)
    @Query(
        "UPDATE Settlement s SET s.status = :status, s.canceledAt = :now, s.updatedAt = :now " +
            "WHERE s.id = :id AND s.deletedAt IS NULL AND s.status = :inProgressStatus",
    )
    fun cancel(
        @Param("id") id: Long,
        @Param("now") now: Instant,
        @Param("status") status: SettlementStatus,
        @Param("inProgressStatus") inProgressStatus: SettlementStatus,
    ): Int

    @Query(
        """
        SELECT s
        FROM Settlement s
        WHERE s.deletedAt IS NULL AND s.status IN :statuses
          AND EXISTS (
              SELECT se.id FROM SettlementExpense se
              WHERE se.settlementId = s.id
                AND (
                    se.payerTripMemberId IN :tripMemberIds
                    OR EXISTS (
                        SELECT sh.id FROM SettlementExpenseShare sh
                        WHERE sh.settlementExpenseId = se.id AND sh.tripMemberId IN :tripMemberIds
                    )
                )
          )
        ORDER BY s.createdAt DESC, s.id DESC
        """,
    )
    fun findIncluding(
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
        @Param("statuses") statuses: Collection<SettlementStatus>,
        pageable: Pageable,
    ): List<Settlement>

    @Query(
        """
        SELECT COUNT(s)
        FROM Settlement s
        WHERE s.deletedAt IS NULL AND s.status IN :statuses
          AND EXISTS (
              SELECT se.id FROM SettlementExpense se
              WHERE se.settlementId = s.id
                AND (
                    se.payerTripMemberId IN :tripMemberIds
                    OR EXISTS (
                        SELECT sh.id FROM SettlementExpenseShare sh
                        WHERE sh.settlementExpenseId = se.id AND sh.tripMemberId IN :tripMemberIds
                    )
                )
          )
        """,
    )
    fun countIncluding(
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
        @Param("statuses") statuses: Collection<SettlementStatus>,
    ): Long

    @Query(
        """
        SELECT new com.ject.module.settlement.domain.FirstIssuedSettlementResult(s.tripId, MIN(s.createdAt))
        FROM Settlement s
        WHERE s.deletedAt IS NULL AND s.status IN :statuses
          AND EXISTS (
              SELECT se.id FROM SettlementExpense se
              WHERE se.settlementId = s.id
                AND (
                    se.payerTripMemberId IN :tripMemberIds
                    OR EXISTS (
                        SELECT sh.id FROM SettlementExpenseShare sh
                        WHERE sh.settlementExpenseId = se.id AND sh.tripMemberId IN :tripMemberIds
                    )
                )
          )
        GROUP BY s.tripId
        """,
    )
    fun findFirstIssuedIncluding(
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
        @Param("statuses") statuses: Collection<SettlementStatus>,
    ): List<FirstIssuedSettlementResult>

    fun existsByTripIdAndStatusIn(
        tripId: Long,
        statuses: Collection<SettlementStatus>,
    ): Boolean

    /**
     * [tripMemberIds] 중 하나가 포함 지출의 결제자나 부담자이거나 송금 관계의 송금인이나 수령인인 [statuses] 정산과,
     * [tripIds] 여행의 [draftStatus] 정산을 정산 ID 오름차순으로 잠그며 조회합니다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        SELECT s
        FROM Settlement s
        WHERE s.deletedAt IS NULL
          AND (
              (s.status = :draftStatus AND s.tripId IN :tripIds)
              OR s.status IN :statuses AND EXISTS (
                  SELECT se.id FROM SettlementExpense se
                  WHERE se.settlementId = s.id
                    AND (
                        se.payerTripMemberId IN :tripMemberIds
                        OR EXISTS (
                            SELECT sh.id FROM SettlementExpenseShare sh
                            WHERE sh.settlementExpenseId = se.id AND sh.tripMemberId IN :tripMemberIds
                        )
                    )
              )
              OR s.status IN :statuses AND EXISTS (
                  SELECT t.id FROM Transfer t
                  WHERE t.settlementId = s.id
                    AND (t.senderTripMemberId IN :tripMemberIds OR t.receiverTripMemberId IN :tripMemberIds)
              )
          )
        ORDER BY s.id
        """,
    )
    fun findForUpdateByParticipants(
        @Param("tripMemberIds") tripMemberIds: Collection<Long>,
        @Param("statuses") statuses: Collection<SettlementStatus>,
        @Param("draftStatus") draftStatus: SettlementStatus,
        @Param("tripIds") tripIds: Collection<Long>,
    ): List<Settlement>

    /** 처음 지운 시각을 남기도록 비어 있을 때만 [now]를 기록합니다. 벌크 UPDATE는 Auditing을 거치지 않으므로 수정 시각도 이 쿼리에서 바꿉니다. */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Settlement s SET s.recordsDeletedAt = COALESCE(s.recordsDeletedAt, :now), s.updatedAt = :now WHERE s.id IN :ids")
    fun recordRecordsDeleted(
        @Param("ids") ids: Collection<Long>,
        @Param("now") now: Instant,
    ): Int

    @Query(
        """
        SELECT new com.ject.module.settlement.domain.WithdrawnSettlementRecordResult(
            s.id, tm.id, CASE WHEN tm.memberId IS NULL THEN tm.updatedAt ELSE m.withdrawnAt END
        )
        FROM Settlement s
        JOIN TripMember tm ON tm.tripId = s.tripId
        LEFT JOIN Member m ON m.id = tm.memberId
        WHERE s.deletedAt IS NULL
          AND tm.status = :withdrawnStatus
          AND (
              s.status IN :closedStatuses
              OR (s.status = :inProgressStatus AND CASE WHEN tm.memberId IS NULL THEN tm.updatedAt ELSE m.withdrawnAt END <= :cutoff)
          )
          AND (
              EXISTS (
                  SELECT se.id FROM SettlementExpense se
                  WHERE se.settlementId = s.id
                    AND (
                        se.payerTripMemberId = tm.id
                        OR EXISTS (
                            SELECT sh.id FROM SettlementExpenseShare sh
                            WHERE sh.settlementExpenseId = se.id AND sh.tripMemberId = tm.id
                        )
                    )
              )
              OR EXISTS (
                  SELECT t.id FROM Transfer t
                  WHERE t.settlementId = s.id AND (t.senderTripMemberId = tm.id OR t.receiverTripMemberId = tm.id)
              )
          )
        ORDER BY s.id, tm.id
        """,
    )
    fun findWithdrawnMemberRecords(
        @Param("withdrawnStatus") withdrawnStatus: TripMemberStatus,
        @Param("closedStatuses") closedStatuses: Collection<SettlementStatus>,
        @Param("inProgressStatus") inProgressStatus: SettlementStatus,
        @Param("cutoff") cutoff: Instant,
    ): List<WithdrawnSettlementRecordResult>
}
