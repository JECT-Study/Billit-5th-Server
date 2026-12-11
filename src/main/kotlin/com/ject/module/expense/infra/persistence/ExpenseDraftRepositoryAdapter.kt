package com.ject.module.expense.infra.persistence

import com.ject.global.persistence.violatedUniqueConstraint
import com.ject.module.expense.domain.ExpenseDraft
import com.ject.module.expense.domain.ExpenseDraftIdempotencyKeyDuplicatedException
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.expense.domain.ExpenseDraftResult
import com.ject.module.expense.domain.ExpenseDraftSummaryResult
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.expense.infra.persistence.jpa.ExpenseDraftJpaRepository
import com.ject.module.trip.domain.TripMemberStatus
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

@Repository
class ExpenseDraftRepositoryAdapter(
    private val expenseDraftJpaRepository: ExpenseDraftJpaRepository,
) : ExpenseDraftRepository {
    override fun saveDraft(draft: ExpenseDraft): Long =
        try {
            checkNotNull(expenseDraftJpaRepository.saveAndFlush(draft).id)
        } catch (exception: DataIntegrityViolationException) {
            if (exception.violatedUniqueConstraint() != IDEMPOTENCY_KEY_UNIQUE_CONSTRAINT) {
                throw exception
            }
            throw ExpenseDraftIdempotencyKeyDuplicatedException(exception)
        }

    override fun findDraft(expenseDraftId: Long): ExpenseDraftResult? = expenseDraftJpaRepository.findResultById(expenseDraftId)

    override fun findDraftByIdempotencyKey(idempotencyKey: UUID): ExpenseDraftResult? =
        expenseDraftJpaRepository.findResultByIdempotencyKey(idempotencyKey)

    override fun findMyDraft(
        expenseDraftId: Long,
        tripId: Long,
        requesterTripMemberId: Long,
    ): ExpenseDraftResult? = expenseDraftJpaRepository.findMine(expenseDraftId, tripId, requesterTripMemberId)

    override fun updateMyDraft(
        expenseDraftId: Long,
        tripId: Long,
        requesterTripMemberId: Long,
        command: SaveExpenseDraftCommand,
        now: Instant,
    ): Boolean =
        expenseDraftJpaRepository.updateMine(
            id = expenseDraftId,
            tripId = tripId,
            requesterTripMemberId = requesterTripMemberId,
            name = command.name,
            splitType = command.splitType,
            currency = command.currency,
            paidDate = command.paidDate,
            paymentMethod = command.paymentMethod,
            payerTripMemberId = command.payerTripMemberId,
            amount = command.amount,
            discountAmount = command.discountAmount,
            exchangeRate = command.exchangeRate,
            exchangeRateSource = command.exchangeRateSource,
            exchangeRateProvider = command.exchangeRateProvider,
            exchangeRateBaseDate = command.exchangeRateBaseDate,
            tripMemberIds = command.tripMemberIds,
            items = command.items,
            now = now,
        ) > 0

    override fun deleteMyDraft(
        expenseDraftId: Long,
        tripId: Long,
        requesterTripMemberId: Long,
    ): Boolean = expenseDraftJpaRepository.deleteMine(expenseDraftId, tripId, requesterTripMemberId) > 0

    override fun findMyTripDrafts(
        tripId: Long,
        requesterTripMemberId: Long,
        offset: Int,
        limit: Int,
    ): List<ExpenseDraftSummaryResult> =
        expenseDraftJpaRepository.findMineInTrip(tripId, requesterTripMemberId, PageRequest.of(offset / limit, limit))

    override fun countMyTripDrafts(
        tripId: Long,
        requesterTripMemberId: Long,
    ): Long = expenseDraftJpaRepository.countByTripIdAndCreatedByTripMemberId(tripId, requesterTripMemberId)

    override fun findMemberDrafts(
        memberId: Long,
        offset: Int,
        limit: Int,
    ): List<ExpenseDraftSummaryResult> =
        expenseDraftJpaRepository.findMemberDrafts(memberId, TripMemberStatus.MEMBER, PageRequest.of(offset / limit, limit))

    override fun countMemberDrafts(memberId: Long): Long = expenseDraftJpaRepository.countMemberDrafts(memberId, TripMemberStatus.MEMBER)

    override fun deleteLeavingMemberDrafts(
        tripId: Long,
        leavingMemberId: Long,
    ): Int = expenseDraftJpaRepository.deleteByTripIdAndMemberId(tripId, leavingMemberId)

    override fun deleteTripDrafts(tripId: Long): Int = expenseDraftJpaRepository.deleteByTripId(tripId)

    /** 네이티브 쿼리의 `IN`은 빈 목록을 받지 못하므로, 관리자인 여행이 없으면 회원의 지출 임시저장본만 지우는 쿼리를 씁니다. */
    override fun deleteWithdrawnMemberDrafts(
        memberId: Long,
        administeredTripIds: Collection<Long>,
    ): Int =
        if (administeredTripIds.isEmpty()) {
            expenseDraftJpaRepository.deleteByMemberId(memberId)
        } else {
            expenseDraftJpaRepository.deleteByMemberIdOrTripIds(memberId, administeredTripIds)
        }

    companion object {
        private const val IDEMPOTENCY_KEY_UNIQUE_CONSTRAINT = "uq_expense_draft_idempotency_key"
    }
}
