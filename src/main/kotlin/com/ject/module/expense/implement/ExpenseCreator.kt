package com.ject.module.expense.implement

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.exchangerate.domain.ExchangeMethod
import com.ject.module.exchangerate.domain.ManualExchangeRate
import com.ject.module.exchangerate.domain.ManualExchangeRateRepository
import com.ject.module.expense.domain.CreateExpenseCommand
import com.ject.module.expense.domain.Expense
import com.ject.module.expense.domain.ExpenseCalculation
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.expense.domain.ExpenseIdempotencyKeyDuplicatedException
import com.ject.module.expense.domain.ExpenseItem
import com.ject.module.expense.domain.ExpenseItemMember
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.expense.domain.ExpenseShareAmount
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.expense.domain.RateSource
import com.ject.module.expense.event.ExpenseCreated
import com.ject.module.member.domain.MemberRepository
import com.ject.module.trip.domain.TripRepository
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

@Component
class ExpenseCreator(
    private val expenseRepository: ExpenseRepository,
    private val expenseDraftRepository: ExpenseDraftRepository,
    private val memberRepository: MemberRepository,
    private val tripRepository: TripRepository,
    private val manualExchangeRateRepository: ManualExchangeRateRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /**
     * 지출과 고유키, 품목, 품목별 부담자와 참여자별 최종 부담액을 한 트랜잭션에 저장하고 지출 ID를 반환합니다. 하나라도 실패하면 모두 저장하지 않습니다.
     *
     * - 품목, 품목별 부담자와 부담액의 저장은 [createItemsAndShareAmounts]를 따릅니다.
     * - 직접 입력한 환율의 개인 환율 자동 저장은 [autoSaveManualExchangeRate]를 따르며 지출과 같은 트랜잭션에서 저장합니다.
     * - 같은 고유키의 지출이 이미 있으면 [ExpenseIdempotencyKeyDuplicatedException]으로 롤백합니다. 기존 지출 조회는 호출하는 쪽이 이 트랜잭션 밖에서 합니다.
     * - 저장 전에 [memberId]의 회원 행을 공유 잠금으로 잠가 회원 탈퇴와 순서를 맞춥니다. 그 사이 탈퇴했으면 401입니다.
     *   탈퇴가 회원 행을 먼저 잠근 뒤 개인 환율을 지우므로, 자동 저장한 개인 환율이 탈퇴 뒤에 남지 않습니다.
     * - 그다음 여행 행을 잠가 여행 삭제와 순서를 맞춥니다. 그 사이 여행이 삭제됐으면 404입니다. 관리자 탈퇴도 회원 행 다음에 여행 행을 바꾸므로 잠금 순서가 같습니다.
     * - [expenseDraftId]가 있으면 [createdByTripMemberId]가 이 여행에 저장한 그 지출 임시저장본을 같은 트랜잭션에서 지웁니다.
     *   지울 지출 임시저장본이 없거나 다른 참여자의 지출 임시저장본이면 지우지 않고 지출 저장을 계속합니다. 지출 저장이 롤백되면 지출 임시저장본도 남습니다.
     * - 지출 임시저장본은 지출 행을 넣기 전에 지웁니다. 지출 행을 넣으면 외래 키 검사가 기록자의 참여 정보 행을 커밋까지 공유 잠금으로 쥐므로,
     *   그 뒤에 지출 임시저장본 잠금을 기다리면 지출 임시저장본을 먼저 잠그고 참여 정보를 바꾸는 같은 회원의 탈퇴와 서로 기다리는 교착이 납니다.
     * - 저장한 뒤 [ExpenseCreated]를 발행합니다. 이 메서드가 지출 저장의 트랜잭션이므로 UseCase 대신 여기서 발행해야 커밋한 뒤에만 알림을 저장합니다.
     *   고유키 중복으로 롤백하면 알림을 저장하지 않습니다.
     */
    @Transactional
    fun create(
        memberId: Long,
        tripId: Long,
        createdByTripMemberId: Long,
        idempotencyKey: UUID,
        command: CreateExpenseCommand,
        calculation: ExpenseCalculation,
        expenseDraftId: Long?,
    ): Long {
        if (!memberRepository.lockIfNotWithdrawn(memberId)) {
            throw BusinessException(CommonErrorCode.UNAUTHORIZED)
        }
        tripRepository.findTripForUpdate(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        if (expenseDraftId != null) {
            // 다른 기기에서 먼저 지운 지출 임시저장본 때문에 지출 저장을 막지 않도록 지운 건수는 확인하지 않습니다.
            expenseDraftRepository.deleteMyDraft(expenseDraftId, tripId, createdByTripMemberId)
        }
        val expenseId =
            expenseRepository.saveExpense(
                Expense(
                    tripId = tripId,
                    idempotencyKey = idempotencyKey,
                    name = command.name,
                    splitType = command.splitType,
                    originalAmount = calculation.originalAmount,
                    discountAmount = calculation.discountAmount,
                    amount = calculation.amount,
                    currency = command.currency,
                    paidDate = command.paidDate,
                    payerTripMemberId = command.payerTripMemberId,
                    createdByTripMemberId = createdByTripMemberId,
                    paymentMethod = command.paymentMethod,
                    exchangeRate = command.exchangeRate,
                    exchangeRateSource = command.exchangeRateSource,
                    exchangeRateProvider = command.exchangeRateProvider,
                    exchangeRateBaseDate = command.exchangeRateBaseDate,
                    krwAmount = calculation.krwAmount,
                    editLockOwnerTripMemberId = null,
                    editLockExpiresAt = null,
                    editLockToken = null,
                    settlementId = null,
                ),
            )
        createItemsAndShareAmounts(tripId, expenseId, command, calculation)
        autoSaveManualExchangeRate(tripId, createdByTripMemberId, command)
        eventPublisher.publishEvent(
            ExpenseCreated(
                tripId = tripId,
                expenseId = expenseId,
                createdByTripMemberId = createdByTripMemberId,
                payerTripMemberId = command.payerTripMemberId,
                shareTripMemberIds = calculation.shares.map { it.tripMemberId }.toSet(),
            ),
        )
        return expenseId
    }

    /**
     * 본인이 현금이나 트래블 카드로 결제한 외화 지출의 환율을 직접 입력했으면 그 환율을 [requesterTripMemberId]의 개인 환율로 자동 저장합니다.
     *
     * - 결제 수단이 `CASH`나 `TRAVEL_CARD`이고, 결제자가 [requesterTripMemberId] 본인이고, 결제 통화가 `KRW`가 아니고, 환율 출처가 `MANUAL`일 때만 저장합니다.
     *   그 밖의 지출은 저장하지 않습니다. 환율 출처가 `MANUAL`이면 개인 환율을 그대로 쓴 지출과 새로 입력한 지출을 구분하지 않고 같은 기준을 적용합니다.
     * - 환전 날짜는 지출의 결제 날짜, 환전 수단은 지출의 결제 수단입니다.
     * - 같은 여행에서 본인이 같은 통화로 등록한 기록 중 지출의 결제 날짜 기준 기본 환율을 정하는 기록과 환율이 같으면 저장하지 않습니다. 자세한 기준은
     *   [ManualExchangeRateRepository.saveIfRateDiffersFromDefault]를 따릅니다.
     * - 트랜잭션은 호출하는 쪽이 엽니다. 저장에 실패하면 지출도 저장하지 않도록 그 트랜잭션을 롤백해야 합니다.
     *   호출하는 쪽은 회원 탈퇴가 지운 뒤에 기록이 남지 않도록 그 트랜잭션에서 먼저 요청한 회원의 행을 공유 잠금으로 잠가야 합니다.
     */
    fun autoSaveManualExchangeRate(
        tripId: Long,
        requesterTripMemberId: Long,
        command: CreateExpenseCommand,
    ) {
        if (command.exchangeRateSource != RateSource.MANUAL ||
            command.currency == ExpenseCurrency.KRW ||
            command.payerTripMemberId != requesterTripMemberId
        ) {
            return
        }
        val exchangeMethod =
            when (command.paymentMethod) {
                PaymentMethod.CASH -> ExchangeMethod.CASH
                PaymentMethod.TRAVEL_CARD -> ExchangeMethod.TRAVEL_CARD
                PaymentMethod.CARD -> return
            }

        manualExchangeRateRepository.saveIfRateDiffersFromDefault(
            manualExchangeRate =
                ManualExchangeRate(
                    tripId = tripId,
                    currency = command.currency.name,
                    rate = command.exchangeRate,
                    exchangeDate = command.paidDate,
                    exchangeMethod = exchangeMethod,
                    createdByTripMemberId = requesterTripMemberId,
                ),
            now = clock.instant(),
        )
    }

    /**
     * 이미 저장된 지출의 품목, 품목별 부담자와 참여자별 최종 부담액을 저장합니다. 지출 생성과, 기존 행을 모두 지운 뒤의 지출 수정이 함께 씁니다.
     *
     * - 품목의 표시 순서는 요청한 순서대로 0부터 매깁니다. 전체 1/N 지출이면 품목과 품목별 부담자는 저장하지 않습니다.
     * - 트랜잭션은 호출하는 쪽이 엽니다. 하나라도 실패하면 그 트랜잭션을 롤백해야 합니다.
     */
    fun createItemsAndShareAmounts(
        tripId: Long,
        expenseId: Long,
        command: CreateExpenseCommand,
        calculation: ExpenseCalculation,
    ) {
        command.items.orEmpty().zip(calculation.items).forEachIndexed { sortOrder, (input, item) ->
            val itemId =
                expenseRepository.saveItem(
                    ExpenseItem(
                        expenseId = expenseId,
                        name = input.name,
                        originalName = input.originalName,
                        amount = item.amount,
                        discountAmount = item.discountAmount,
                        sortOrder = sortOrder,
                    ),
                )
            expenseRepository.saveItemMembers(
                input.tripMemberIds.map { ExpenseItemMember(expenseItemId = itemId, tripMemberId = it, expenseId = expenseId) },
            )
        }

        expenseRepository.saveShareAmounts(
            calculation.shares.map {
                ExpenseShareAmount(
                    expenseId = expenseId,
                    tripMemberId = it.tripMemberId,
                    tripId = tripId,
                    amount = it.amount,
                    krwAmount = it.krwAmount,
                )
            },
        )
    }
}
