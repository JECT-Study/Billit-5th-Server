package com.ject.module.expense.infra.persistence.jpa

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.ExpenseDraft
import com.ject.module.expense.domain.ExpenseDraftItem
import com.ject.module.expense.domain.ExpenseDraftResult
import com.ject.module.expense.domain.ExpenseDraftSummaryResult
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.expense.domain.RateSource
import com.ject.module.expense.domain.SplitType
import com.ject.module.trip.domain.TripMemberStatus
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 지출 임시저장본 상세를 DB에 저장된 값 그대로 읽습니다. 마지막 임시 저장 시각도 DB의 정밀도로 읽습니다. */
private const val DRAFT_RESULT_SELECT =
    """
    SELECT new com.ject.module.expense.domain.ExpenseDraftResult(
        d.id, d.tripId, d.createdByTripMemberId, d.name, d.splitType, d.currency, d.paidDate, d.paymentMethod,
        d.payerTripMemberId, d.amount, d.discountAmount, d.exchangeRate, d.exchangeRateSource,
        d.exchangeRateProvider, d.exchangeRateBaseDate, d.tripMemberIds, d.items, d.updatedAt
    )
    FROM ExpenseDraft d
    """

private const val DRAFT_SUMMARY_SELECT =
    """
    SELECT new com.ject.module.expense.domain.ExpenseDraftSummaryResult(
        d.id, d.tripId, t.name, d.name, d.amount, d.currency, d.updatedAt
    )
    """

interface ExpenseDraftJpaRepository : JpaRepository<ExpenseDraft, Long> {
    @Query("$DRAFT_RESULT_SELECT WHERE d.id = :id")
    fun findResultById(
        @Param("id") id: Long,
    ): ExpenseDraftResult?

    @Query("$DRAFT_RESULT_SELECT WHERE d.idempotencyKey = :idempotencyKey")
    fun findResultByIdempotencyKey(
        @Param("idempotencyKey") idempotencyKey: UUID,
    ): ExpenseDraftResult?

    @Query("$DRAFT_RESULT_SELECT WHERE d.id = :id AND d.tripId = :tripId AND d.createdByTripMemberId = :requesterTripMemberId")
    fun findMine(
        @Param("id") id: Long,
        @Param("tripId") tripId: Long,
        @Param("requesterTripMemberId") requesterTripMemberId: Long,
    ): ExpenseDraftResult?

    /** 벌크 UPDATE는 Auditing을 거치지 않으므로 마지막 임시 저장 시각도 이 쿼리에서 바꿉니다. 이 Entity는 생성에만 쓰므로 영속성 컨텍스트는 비우지 않습니다. */
    @Modifying
    @Query(
        """
        UPDATE ExpenseDraft d
        SET d.name = :name,
            d.splitType = :splitType,
            d.currency = :currency,
            d.paidDate = :paidDate,
            d.paymentMethod = :paymentMethod,
            d.payerTripMemberId = :payerTripMemberId,
            d.amount = :amount,
            d.discountAmount = :discountAmount,
            d.exchangeRate = :exchangeRate,
            d.exchangeRateSource = :exchangeRateSource,
            d.exchangeRateProvider = :exchangeRateProvider,
            d.exchangeRateBaseDate = :exchangeRateBaseDate,
            d.tripMemberIds = :tripMemberIds,
            d.items = :items,
            d.updatedAt = :now
        WHERE d.id = :id AND d.tripId = :tripId AND d.createdByTripMemberId = :requesterTripMemberId
        """,
    )
    fun updateMine(
        @Param("id") id: Long,
        @Param("tripId") tripId: Long,
        @Param("requesterTripMemberId") requesterTripMemberId: Long,
        @Param("name") name: String,
        @Param("splitType") splitType: SplitType,
        @Param("currency") currency: ExpenseCurrency?,
        @Param("paidDate") paidDate: LocalDate?,
        @Param("paymentMethod") paymentMethod: PaymentMethod?,
        @Param("payerTripMemberId") payerTripMemberId: Long?,
        @Param("amount") amount: BigDecimal?,
        @Param("discountAmount") discountAmount: BigDecimal?,
        @Param("exchangeRate") exchangeRate: BigDecimal?,
        @Param("exchangeRateSource") exchangeRateSource: RateSource?,
        @Param("exchangeRateProvider") exchangeRateProvider: String?,
        @Param("exchangeRateBaseDate") exchangeRateBaseDate: LocalDate?,
        @Param("tripMemberIds") tripMemberIds: List<Long>,
        @Param("items") items: List<ExpenseDraftItem>,
        @Param("now") now: Instant,
    ): Int

    @Modifying
    @Query("DELETE FROM ExpenseDraft d WHERE d.id = :id AND d.tripId = :tripId AND d.createdByTripMemberId = :requesterTripMemberId")
    fun deleteMine(
        @Param("id") id: Long,
        @Param("tripId") tripId: Long,
        @Param("requesterTripMemberId") requesterTripMemberId: Long,
    ): Int

    @Query(
        """
        $DRAFT_SUMMARY_SELECT
        FROM ExpenseDraft d, Trip t
        WHERE t.id = d.tripId AND d.tripId = :tripId AND d.createdByTripMemberId = :requesterTripMemberId
        ORDER BY d.updatedAt DESC, d.id DESC
        """,
    )
    fun findMineInTrip(
        @Param("tripId") tripId: Long,
        @Param("requesterTripMemberId") requesterTripMemberId: Long,
        pageable: Pageable,
    ): List<ExpenseDraftSummaryResult>

    fun countByTripIdAndCreatedByTripMemberId(
        tripId: Long,
        createdByTripMemberId: Long,
    ): Long

    /** 여행의 순서는 내 여행 목록과 같이 여행을 만든 시각의 역순, 같으면 여행 ID의 역순입니다. */
    @Query(
        """
        $DRAFT_SUMMARY_SELECT
        FROM ExpenseDraft d, TripMember tm, Trip t
        WHERE tm.id = d.createdByTripMemberId AND t.id = d.tripId
          AND tm.memberId = :memberId AND tm.status = :memberStatus AND t.deletedAt IS NULL
        ORDER BY t.createdAt DESC, d.tripId DESC, d.updatedAt DESC, d.id DESC
        """,
    )
    fun findMemberDrafts(
        @Param("memberId") memberId: Long,
        @Param("memberStatus") memberStatus: TripMemberStatus,
        pageable: Pageable,
    ): List<ExpenseDraftSummaryResult>

    @Query(
        """
        SELECT COUNT(d)
        FROM ExpenseDraft d, TripMember tm, Trip t
        WHERE tm.id = d.createdByTripMemberId AND t.id = d.tripId
          AND tm.memberId = :memberId AND tm.status = :memberStatus AND t.deletedAt IS NULL
        """,
    )
    fun countMemberDrafts(
        @Param("memberId") memberId: Long,
        @Param("memberStatus") memberStatus: TripMemberStatus,
    ): Long

    /**
     * 여러 지출 임시저장본을 지우는 아래 쿼리는 하위 쿼리의 `ORDER BY id FOR UPDATE`로 지출 임시저장본 ID 오름차순으로 행 잠금을 먼저 얻습니다.
     * 서로 관리자인 두 회원이 동시에 탈퇴하는 것처럼 같은 행들을 다른 순서로 지우면 교착이 나기 때문입니다.
     * 여행 삭제 시각처럼 먼저 바꾼 값이 SQL 순서로도 먼저 반영되도록 실행 전에 영속성 컨텍스트를 flush하고, 컨텍스트는 비우지 않습니다.
     */
    @Modifying(flushAutomatically = true)
    @Query(
        """
        DELETE FROM expense_draft
        WHERE id IN (
            SELECT d.id FROM expense_draft d
            WHERE d.trip_id = :tripId
              AND d.created_by_trip_member_id IN (SELECT tm.id FROM trip_member tm WHERE tm.trip_id = :tripId AND tm.member_id = :memberId)
            ORDER BY d.id FOR UPDATE OF d
        )
        """,
        nativeQuery = true,
    )
    fun deleteByTripIdAndMemberId(
        @Param("tripId") tripId: Long,
        @Param("memberId") memberId: Long,
    ): Int

    @Modifying(flushAutomatically = true)
    @Query(
        """
        DELETE FROM expense_draft
        WHERE id IN (SELECT id FROM expense_draft WHERE trip_id = :tripId ORDER BY id FOR UPDATE)
        """,
        nativeQuery = true,
    )
    fun deleteByTripId(
        @Param("tripId") tripId: Long,
    ): Int

    @Modifying(flushAutomatically = true)
    @Query(
        """
        DELETE FROM expense_draft
        WHERE id IN (
            SELECT d.id FROM expense_draft d
            WHERE d.created_by_trip_member_id IN (SELECT tm.id FROM trip_member tm WHERE tm.member_id = :memberId)
            ORDER BY d.id FOR UPDATE OF d
        )
        """,
        nativeQuery = true,
    )
    fun deleteByMemberId(
        @Param("memberId") memberId: Long,
    ): Int

    /** [deleteByMemberId]의 지출 임시저장본과 [tripIds] 여행의 모든 지출 임시저장본을 한 번에 같은 순서로 잠가 지웁니다. [tripIds]는 비어 있으면 안 됩니다. */
    @Modifying(flushAutomatically = true)
    @Query(
        """
        DELETE FROM expense_draft
        WHERE id IN (
            SELECT d.id FROM expense_draft d
            WHERE d.trip_id IN (:tripIds)
               OR d.created_by_trip_member_id IN (SELECT tm.id FROM trip_member tm WHERE tm.member_id = :memberId)
            ORDER BY d.id FOR UPDATE OF d
        )
        """,
        nativeQuery = true,
    )
    fun deleteByMemberIdOrTripIds(
        @Param("memberId") memberId: Long,
        @Param("tripIds") tripIds: Collection<Long>,
    ): Int
}
