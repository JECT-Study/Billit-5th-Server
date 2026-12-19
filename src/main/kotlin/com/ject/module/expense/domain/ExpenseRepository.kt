package com.ject.module.expense.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

interface ExpenseRepository {
    /**
     * 새 지출을 저장하고 지출 ID를 반환합니다.
     *
     * - 같은 지출 생성 고유키의 지출이 이미 저장돼 있어 `uq_expense_idempotency_key` 위반이면 [ExpenseIdempotencyKeyDuplicatedException]을 던집니다. 다른 DB 오류는 그대로 던집니다.
     * - 트랜잭션: 호출하는 쪽의 트랜잭션에 참여합니다. 제약 위반이 난 트랜잭션은 더 쓸 수 없으므로 예외를 트랜잭션 밖으로 전파해 롤백합니다.
     */
    fun saveExpense(expense: Expense): Long

    /** 품목을 저장하고 품목 ID를 반환합니다. DB 오류는 그대로 던집니다. 트랜잭션은 호출하는 쪽이 엽니다. */
    fun saveItem(item: ExpenseItem): Long

    /** 품목별 부담자 연결을 저장합니다. DB 오류는 그대로 던집니다. 트랜잭션은 호출하는 쪽이 엽니다. */
    fun saveItemMembers(itemMembers: List<ExpenseItemMember>)

    /** 참여자별 최종 부담액을 저장합니다. DB 오류는 그대로 던집니다. 트랜잭션은 호출하는 쪽이 엽니다. */
    fun saveShareAmounts(shareAmounts: List<ExpenseShareAmount>)

    /** 지출 생성 고유키로 만든 지출을 조회합니다. 삭제된 지출도 반환하며, 그 키로 만든 지출이 없으면 `null`입니다. */
    fun findExpenseByIdempotencyKey(idempotencyKey: UUID): Expense?

    /** 지출을 조회합니다. 삭제된 지출도 반환하며, 없으면 `null`입니다. */
    fun findExpense(expenseId: Long): Expense?

    /** 지출의 품목을 표시 순서대로 조회합니다. */
    fun findItems(expenseId: Long): List<ExpenseItem>

    /** 지출의 모든 품목별 부담자 연결을 조회합니다. 순서는 보장하지 않습니다. */
    fun findItemMembers(expenseId: Long): List<ExpenseItemMember>

    /** 지출의 참여자별 최종 부담액을 여행 참여자 ID 순서대로 조회합니다. */
    fun findShareAmounts(expenseId: Long): List<ExpenseShareAmount>

    /**
     * [tripMemberIds]의 여행 참여자마다 원화 부담액을 더한 합계를 조회합니다. 다른 업무가 참여자의 누적액을 보여 줄 때 씁니다.
     *
     * - 삭제된 지출의 부담액은 더하지 않습니다. 결제 날짜와 정산 여부로는 제한하지 않습니다.
     * - 삭제되지 않은 지출의 부담액 행이 없는 참여자는 결과에서 빠지며 순서는 보장하지 않습니다. 빈 묶음을 넘기면 빈 목록을 반환합니다. 호출하는 쪽은 결과에 없는 참여자의 합계를 0원으로 봅니다.
     */
    fun findShareTotals(tripMemberIds: Collection<Long>): List<ExpenseShareTotalResult>

    /**
     * 여행의 삭제되지 않은 지출을 결제 날짜의 역순, 같으면 지출 ID의 역순으로 [offset]부터 [limit]개 조회합니다.
     *
     * 결제 날짜가 [fromDate]부터 [toDate]까지(양 끝 포함)인 지출만 조회하며, 날짜가 `null`이면 그 경계를 두지 않습니다.
     */
    fun findExpenses(
        tripId: Long,
        fromDate: LocalDate?,
        toDate: LocalDate?,
        offset: Int,
        limit: Int,
    ): List<Expense>

    /** [settlementId]의 정산이 점유한 지출의 ID를 오름차순으로 조회합니다. */
    fun findExpenseIdsBySettlementId(settlementId: Long): List<Long>

    /** 결제 또는 부담한 지출 중 미확정 지출 수와, 그 지출을 포함해 진행 중인 서로 다른 정산 수를 조회합니다. */
    fun findMemberSettlementCounts(
        tripId: Long,
        tripMemberId: Long,
    ): ExpenseSettlementCounts

    /**
     * [settlementId]의 정산이 점유한 지출의 이름, 결제 날짜, 결제자, 결제액과 참여자별 부담액을 지출 ID 오름차순으로 조회합니다. 정산 업무가 미리보기와 확정의 계산에 씁니다.
     *
     * - 대상은 [findExpenseIdsBySettlementId]와 같습니다. 정산이 점유한 지출은 삭제할 수 없으므로 삭제 여부로 거르지 않습니다.
     * - 지출 수와 관계없이 지출 조회 한 번과 부담액 조회 한 번으로 읽습니다. 행을 잠그지 않습니다.
     * - 두 조회가 같은 지출을 보려면, 호출하는 쪽이 같은 트랜잭션에서 그 정산 행을 잠가 점유가 풀리지 않게 한 뒤에 부릅니다.
     *   정산이 점유한 지출은 수정하거나 삭제할 수 없어 그동안 금액과 부담액이 바뀌지 않습니다.
     */
    fun findExpenseAmountsBySettlementId(settlementId: Long): List<ExpenseAmountResult>

    /** 여행에 삭제되지 않은 지출이 하나라도 있는지 조회합니다. */
    fun existsActiveExpense(tripId: Long): Boolean

    /** [findExpenses]와 같은 조건에 맞는 전체 지출 수를 조회합니다. */
    fun countExpenses(
        tripId: Long,
        fromDate: LocalDate?,
        toDate: LocalDate?,
    ): Long

    /**
     * 정산이 점유하지 않았고 [now]보다 늦게 만료되는 잠금이 없는 지출에 잠금을 걸면 `true`입니다. 만료된 잠금은 소유자와 관계없이 바꾸고, 같은 소유자의 유효한 잠금은 바꾸지 않습니다.
     * 잠금 칼럼만 바꾸며 수정 시각(`updated_at`)은 그대로 둡니다. 호출하는 쪽의 트랜잭션에서 조건부 UPDATE 한 번으로 실행해 경쟁하는 요청 중 하나만 성공하며,
     * 실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun acquireEditLock(
        expenseId: Long,
        tripId: Long,
        ownerTripMemberId: Long,
        token: UUID,
        expiresAt: Instant,
        now: Instant,
    ): Boolean

    /**
     * 소유자와 토큰이 같고 [now]보다 늦게 만료되는 잠금의 만료 시각에 [extension]을 더하고, 갱신 뒤 DB에 저장된 만료 시각을 반환합니다.
     * 잠금이 없거나 소유자나 토큰이 다르거나 만료됐으면 `null`입니다. 수정 시각과 트랜잭션은 [acquireEditLock]과 같습니다.
     */
    fun extendEditLock(
        expenseId: Long,
        tripId: Long,
        ownerTripMemberId: Long,
        token: UUID,
        extension: Duration,
        now: Instant,
    ): Instant?

    /** 소유자와 토큰이 같은 잠금을 만료 여부와 관계없이 비우면 `true`입니다. 수정 시각과 트랜잭션은 [acquireEditLock]과 같습니다. */
    fun releaseEditLock(
        expenseId: Long,
        tripId: Long,
        ownerTripMemberId: Long,
        token: UUID,
    ): Boolean

    /**
     * 소유자와 토큰이 같고 [now]보다 늦게 만료되는 잠금이 있는 지출의 결제 정보와 금액을 [command]와 [calculation]의 값으로 바꾸고, 수정 시각을 [now]로 기록하면 `true`입니다.
     *
     * - 잠금이 없거나 소유자나 토큰이 다르거나 만료됐거나, 정산이 점유했거나 삭제된 지출이면 아무것도 바꾸지 않고 `false`입니다.
     * - 지출 생성 고유키, 기록자, 환율 제공 기관과 잠금 칼럼은 바꾸지 않습니다. 품목, 품목별 부담자와 참여자별 부담액도 바꾸지 않습니다.
     * - 호출하는 쪽의 트랜잭션에서 조건부 UPDATE 한 번으로 실행하며, 이때 얻은 지출 행의 잠금은 그 트랜잭션이 끝날 때 풀립니다.
     *   실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun updateExpenseIfEditLocked(
        expenseId: Long,
        tripId: Long,
        ownerTripMemberId: Long,
        token: UUID,
        command: CreateExpenseCommand,
        calculation: ExpenseCalculation,
        now: Instant,
    ): Boolean

    /**
     * 지출의 품목, 품목별 부담자 연결과 참여자별 최종 부담액 행을 모두 지웁니다. 지출 수정에서 요청한 값으로 다시 저장하기 직전에만 씁니다.
     *
     * 삭제 시각을 남기지 않고 행을 지우며 바로 실행합니다. 지출 행은 지우지 않습니다. 트랜잭션은 호출하는 쪽이 엽니다.
     */
    fun deleteItemsAndShareAmounts(expenseId: Long)

    /** 결제자가 탈퇴했고 탈퇴 시각(비로그인 참여자는 참여 정보의 수정 시각)이 [cutoff] 이하인 지출을 삭제 여부와 관계없이 지출 ID 오름차순으로 조회합니다. 정산 준비(`DRAFT`)가 점유한 지출은 뺍니다. 행을 잠그지 않습니다. */
    fun findExpiredWithdrawnPayerExpenses(cutoff: Instant): List<Expense>

    /** 결제자가 탈퇴했고 점유한 정산이 완료(`COMPLETED`)됐으며 품목이 남은 지출의 ID를 오름차순으로 조회합니다. 행을 잠그지 않습니다. */
    fun findSettledWithdrawnPayerExpenseIdsWithItems(): List<Long>

    /** 지출의 품목과 품목별 부담자 연결 행을 지웁니다. 지출 행과 참여자별 부담액은 그대로 둡니다. 트랜잭션은 호출하는 쪽이 엽니다. */
    fun deleteItems(expenseId: Long)

    /**
     * 관리자가 탈퇴했고 그 회원의 탈퇴 시각이 [cutoff] 이하인 여행의 지출 중 정산의 포함 지출(`settlement_expense`)이 참조하지 않는 지출의 ID를
     * 삭제 여부와 관계없이 오름차순으로 조회합니다. 행을 잠그지 않습니다.
     */
    fun findExpiredWithdrawnAdminTripExpenseIds(cutoff: Instant): List<Long>

    /**
     * 지출의 품목, 품목별 부담자 연결, 참여자별 부담액과 지출 행을 지웁니다. 탈퇴 회원이 결제한 지출이나 관리자가 탈퇴한 여행의 지출의 보관 기간이 끝났을 때만 씁니다.
     *
     * 지출을 참조하는 정산의 포함 지출(`settlement_expense`) 행은 호출하는 쪽이 먼저 지웁니다. 남아 있으면 외래 키 위반으로 DB 오류를 던집니다. 트랜잭션은 호출하는 쪽이 엽니다.
     */
    fun deleteExpensePermanently(expenseId: Long)

    /**
     * 정산이 점유하지 않았고 [now]보다 늦게 만료되는 수정 잠금이 없는 지출의 삭제 시각과 수정 시각을 [now]로 기록하면 `true`입니다.
     *
     * - 유효한 수정 잠금이 있거나(소유자와 관계없이), 정산이 점유했거나 이미 삭제된 지출이면 아무것도 바꾸지 않고 `false`입니다. 만료 시각이 [now]와 같은 잠금은 만료된 것으로 봅니다.
     * - 행을 지우지 않습니다. 지출 생성 고유키, 잠금 칼럼, 품목, 품목별 부담자와 참여자별 부담액은 그대로 둡니다.
     * - 호출하는 쪽의 트랜잭션에서 조건부 UPDATE 한 번으로 실행해 수정 잠금 획득이나 다른 삭제와 경쟁해도 하나만 성공합니다.
     *   실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun deleteExpenseIfUnlocked(
        expenseId: Long,
        tripId: Long,
        now: Instant,
    ): Boolean

    /**
     * 정산 준비가 [expenseIds]의 지출을 [settlementId]의 정산에 점유시키고, 점유한 지출 수를 반환합니다.
     *
     * - 호출 전 확인: 요청한 회원이 확정된 여행의 관리자이고 [settlementId]가 같은 트랜잭션에서 저장한 그 여행의 준비 정산인지 호출하는 쪽이 확인합니다.
     * - 변경 조건: [tripId]의 삭제되지 않은 지출 중 정산이 점유하지 않았고 [now]보다 늦게 만료되는 수정 잠금이 없는 지출만 점유합니다.
     *   만료 시각이 [now]와 같은 수정 잠금은 만료된 것으로 보고 점유하면서 비웁니다. 유효한 수정 잠금은 소유자와 관계없이 바꾸지 않습니다.
     * - 반환값과 실패: 조건에 맞지 않는 지출은 건너뛰므로 반환값이 [expenseIds]의 수보다 작을 수 있습니다. 일부만 점유하면 안 되면 호출하는 쪽이 트랜잭션을 롤백합니다.
     * - 트랜잭션: 호출하는 쪽의 트랜잭션에서 조건부 UPDATE 한 번으로 실행하며, 다른 정산 준비와 교착 상태가 생기지 않도록 지출 ID 오름차순으로 행 잠금을 얻습니다.
     *   잠금 칼럼과 `settlement_id`만 바꾸며 수정 시각(`updated_at`)은 그대로 둡니다. 실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun occupyForSettlement(
        expenseIds: Collection<Long>,
        tripId: Long,
        settlementId: Long,
        now: Instant,
    ): Int

    /**
     * [expenseIds] 중 [settlementId]의 정산이 점유하지 못한 지출의 ID와 그 이유를 조회합니다.
     * [occupyForSettlement]가 일부만 점유한 뒤 같은 트랜잭션에서 부르면, 점유하지 못한 지출마다 이유를 알 수 있습니다.
     *
     * - 이유의 우선순위: [tripId]의 지출이 아니거나 없거나 삭제됐으면 [ExpenseUnavailableReason.NOT_FOUND], 다른 정산이 점유했으면 [ExpenseUnavailableReason.IN_OTHER_SETTLEMENT],
     *   [now]보다 늦게 만료되는 수정 잠금이 있으면 [ExpenseUnavailableReason.EDIT_LOCKED]입니다.
     * - 점유한 지출은 담지 않습니다.
     */
    fun findUnavailableReasons(
        expenseIds: Collection<Long>,
        tripId: Long,
        settlementId: Long,
        now: Instant,
    ): Map<Long, ExpenseUnavailableReason>

    /**
     * [settlementId]의 정산이 점유한 [tripId]의 지출을 모두 풀고, 푼 지출 수를 반환합니다.
     *
     * - 호출 전 확인: 같은 트랜잭션에서 그 정산 행을 잠그고, 발행 전 준비(`DRAFT`)를 취소하거나 만료 정리할 수 있는지, 또는 발행 정산을 취소할 수 있는지 호출하는 쪽이 확인합니다.
     * - 변경 조건: 삭제된 지출도 풉니다. `settlement_id`만 비우며 수정 잠금 칼럼과 수정 시각(`updated_at`)은 그대로 둡니다.
     * - 트랜잭션: 호출하는 쪽의 트랜잭션에서 UPDATE 한 번으로 실행하며, [occupyForSettlement]와 같이 지출 ID 오름차순으로 행 잠금을 얻습니다.
     *   실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun releaseSettlementOccupation(
        settlementId: Long,
        tripId: Long,
    ): Int
}
