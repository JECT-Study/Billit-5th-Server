package com.ject.module.settlement.domain

import java.time.Instant

interface SettlementRepository {
    /** 정산을 저장하고 정산 ID를 반환합니다. DB 오류는 그대로 던집니다. 트랜잭션은 호출하는 쪽이 엽니다. */
    fun saveSettlement(settlement: Settlement): Long

    /** 정산을 조회합니다. 논리 삭제한 정산도 반환하며, 없으면 `null`입니다. */
    fun findSettlement(settlementId: Long): Settlement?

    /**
     * [findSettlement]와 같은 정산을 조회하면서 정산 행에 쓰기 잠금을 겁니다.
     *
     * 준비 잠금의 연장, 취소와 만료 정리가 같은 정산을 동시에 바꾸지 못하게 하며, 잠금을 얻은 뒤의 상태로 판단하게 합니다.
     * 트랜잭션: 호출하는 쪽의 트랜잭션이 필요하며, 잠금은 그 트랜잭션이 끝날 때 풀립니다.
     */
    fun findSettlementForUpdate(settlementId: Long): Settlement?

    /** [tripId]의 삭제되지 않은 `DRAFT` 중 준비 잠금이 [now] 이하에 만료된 정산의 ID를 오름차순으로 조회합니다. 행을 잠그지 않습니다. */
    fun findExpiredPreparationIds(
        tripId: Long,
        now: Instant,
    ): List<Long>

    /**
     * 준비 잠금의 만료 시각을 [expiresAt]으로 바꿉니다. 잠금만 바꾸므로 수정 시각(`updated_at`)은 그대로 둡니다.
     *
     * 호출하는 쪽이 같은 트랜잭션에서 [findSettlementForUpdate]로 행을 잠그고 연장할 수 있는 준비인지 확인한 뒤에만 부릅니다.
     * 실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun extendPreparationLock(
        settlementId: Long,
        expiresAt: Instant,
    )

    /**
     * 발행 전 준비(`DRAFT`)의 정산 방식을 [settlementMethod]로, 정산 통화를 [settlementCurrency]로 바꾸고 수정 시각을 [now]로 기록합니다.
     *
     * 호출하는 쪽이 같은 트랜잭션에서 [findSettlementForUpdate]로 행을 잠그고 방식을 고를 수 있는 준비인지 확인한 뒤에만 부릅니다.
     * 삭제되지 않은 `DRAFT`만 바꾸며, 바꾼 행이 없으면 예외를 던져 트랜잭션을 롤백하게 합니다.
     * 준비 잠금의 만료 시각은 바꾸지 않습니다. 실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun changeSettlementMethod(
        settlementId: Long,
        settlementMethod: SettlementMethod,
        settlementCurrency: String?,
        now: Instant,
    )

    /**
     * 발행 전 준비(`DRAFT`)를 논리 삭제하며 삭제 시각과 수정 시각을 [now]로 기록합니다. 행을 지우거나 `CANCELED`로 바꾸지 않습니다.
     *
     * 호출하는 쪽이 같은 트랜잭션에서 [findSettlementForUpdate]로 행을 잠그고 지울 수 있는 준비인지 확인한 뒤에만 부릅니다.
     * 삭제되지 않은 `DRAFT`만 지우며, 지운 행이 없으면 [IllegalStateException]을 던져 트랜잭션을 롤백하게 합니다.
     * 실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun deletePreparation(
        settlementId: Long,
        now: Instant,
    )

    /**
     * 발행하는 정산에 포함한 지출을 [expenseIds]마다 한 행씩, 그 지출의 부담액을 부담자마다 한 행씩 저장합니다.
     *
     * 지출 이름, 결제 날짜, 결제수단, 결제자, 통화, 결제액, 환율, 원화 환산액과 부담액을 지금 값으로 복사하므로,
     * 뒤에 지출을 바꿔도 저장한 스냅샷은 바뀌지 않습니다. 포함 지출의 생성 시각과 수정 시각은 [now]로 기록합니다.
     *
     * 호출하는 쪽이 같은 트랜잭션에서 [findSettlementForUpdate]로 행을 잠그고 발행할 수 있는 준비인지,
     * [expenseIds]가 그 정산이 점유한 [tripId]의 지출인지 확인한 뒤에만 부릅니다.
     * 지출 수와 관계없이 INSERT 두 번으로 저장하고 포함 지출은 지출 ID 오름차순으로 넣습니다.
     * [settlementId]가 점유하지 않았거나 삭제된 지출이 있으면 [IllegalStateException]을 던져 트랜잭션을 롤백하게 합니다.
     * 같은 정산에 같은 지출을 두 번 넣으면 `uq_settlement_expense_settlement_id_expense_id` 위반이며, DB 오류는 그대로 던져 트랜잭션을 롤백하게 합니다.
     * 실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun saveSettlementExpenses(
        settlementId: Long,
        tripId: Long,
        expenseIds: Collection<Long>,
        now: Instant,
    )

    /**
     * 발행하는 정산의 통화별 총액 [totals]와 참여자별 결제액과 부담액 [balances]를 저장합니다. 조회는 이 값을 쓰며 다시 계산하지 않습니다.
     *
     * 호출하는 쪽이 같은 트랜잭션에서 [findSettlementForUpdate]로 행을 잠그고 발행할 수 있는 준비인지 확인한 뒤에만 부릅니다.
     * 같은 정산에 두 번 저장하면 유니크 제약 위반이며, DB 오류는 그대로 던져 트랜잭션을 롤백하게 합니다.
     */
    fun saveSettlementResult(
        totals: List<SettlementTotal>,
        balances: List<SettlementBalance>,
    )

    /**
     * 발행하는 정산의 송금 관계를 저장하고, 저장한 순서대로 송금 ID를 반환합니다. 빈 목록이면 아무것도 저장하지 않습니다.
     *
     * 호출하는 쪽이 같은 트랜잭션에서 [findSettlementForUpdate]로 행을 잠그고 발행할 수 있는 준비인지 확인한 뒤에만 부릅니다.
     * 금액이 0인 송금 관계는 넘기지 않습니다. DB 오류는 그대로 던져 트랜잭션을 롤백하게 합니다.
     */
    fun saveTransfers(transfers: List<Transfer>): List<Long>

    /**
     * 발행 전 준비(`DRAFT`)를 [status]로 발행하며 발행 시각(`created_at`)과 수정 시각을 [now]로 기록하고 준비 잠금의 만료 시각을 비웁니다.
     *
     * 호출하는 쪽이 같은 트랜잭션에서 [findSettlementForUpdate]로 행을 잠그고 발행할 수 있는 준비인지 확인한 뒤에만 부릅니다.
     * [status]는 송금 관계가 있으면 `IN_PROGRESS`, 없으면 `COMPLETED`이며, 다른 상태를 넘기면 [IllegalArgumentException]을 던집니다.
     * 삭제되지 않은 `DRAFT`만 발행하며, 바꾼 행이 없으면 [IllegalStateException]을 던져 포함 지출 연결과 송금 관계 저장까지 롤백하게 합니다.
     * 정산 방식, 정산 통화, 준비를 시작한 관리자와 잠금 토큰은 바꾸지 않습니다. 실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun publishSettlement(
        settlementId: Long,
        status: SettlementStatus,
        now: Instant,
    )

    /** 송금 관계를 조회합니다. 없으면 `null`입니다. 행을 잠그지 않으므로 수령 확인 여부는 정산 행을 잠근 뒤 읽어야 최신입니다. */
    fun findTransfer(transferId: Long): Transfer?

    /**
     * 아직 수령을 확인하지 않은 송금 관계에 수령 확인 시각과 수정 시각을 [now]로 기록합니다.
     *
     * 호출하는 쪽이 같은 트랜잭션에서 [findSettlementForUpdate]로 송금 관계의 정산 행을 잠그고 수령을 확인할 수 있는 송금인지 확인한 뒤에만 부릅니다.
     * 수령 확인 시각이 비어 있는 행만 바꾸며, 바꾼 행이 없으면 [IllegalStateException]을 던져 트랜잭션을 롤백하게 합니다.
     * 실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun recordTransferReceipt(
        transferId: Long,
        now: Instant,
    )

    /** [settlementId]에서 수령을 확인하지 않은 송금 관계의 수령인 여행 참여자 ID입니다. 한 수령인이 여러 번 나올 수 있고 순서는 보장하지 않습니다. */
    fun findUnreceivedReceiverIds(settlementId: Long): List<Long>

    /**
     * [tripMemberIds]가 송금인이나 수령인이고 수령을 확인하지 않은 송금 관계의 건수를 여행별로 셉니다.
     * 삭제되지 않은 `IN_PROGRESS` 정산만 세고 건수가 0인 여행은 반환하지 않습니다. [tripMemberIds]가 빈 목록이면 조회하지 않습니다.
     */
    fun countIncompleteTransfers(tripMemberIds: Collection<Long>): List<IncompleteTransferCountResult>

    /**
     * 정산중(`IN_PROGRESS`)인 정산을 `COMPLETED`로 바꾸고 수정 시각을 [now]로 기록합니다.
     *
     * 호출하는 쪽이 같은 트랜잭션에서 [findSettlementForUpdate]로 행을 잠그고 확인할 수 있는 송금이 모두 확인됐는지 판단한 뒤에만 부릅니다.
     * 삭제되지 않은 `IN_PROGRESS`만 바꾸며, 바꾼 행이 없으면 [IllegalStateException]을 던져 수령 확인 기록까지 롤백하게 합니다.
     * 실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun completeSettlement(
        settlementId: Long,
        now: Instant,
    )

    /** [settlementId]에 수령을 확인한 송금 관계가 하나라도 있는지 확인합니다. */
    fun existsReceivedTransfer(settlementId: Long): Boolean

    /**
     * 정산중(`IN_PROGRESS`)인 정산을 `CANCELED`로 바꾸고 취소 시각과 수정 시각을 [now]로 기록합니다. 포함 지출 스냅샷과 송금 관계는 바꾸지 않습니다.
     *
     * 호출하는 쪽이 같은 트랜잭션에서 [findSettlementForUpdate]로 행을 잠그고 수령 확인이 없는지 확인한 뒤에만 부릅니다.
     * 삭제되지 않은 `IN_PROGRESS`만 바꾸며, 바꾼 행이 없으면 [IllegalStateException]을 던져 지출 점유 해제까지 롤백하게 합니다.
     * 실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다.
     */
    fun cancelSettlement(
        settlementId: Long,
        now: Instant,
    )

    /** 여행에 진행 중이거나 완료한 정산(`IN_PROGRESS`, `COMPLETED`)이 있는지 확인합니다. `CANCELED`와 `DRAFT`는 세지 않습니다. */
    fun existsActiveOrCompletedSettlement(tripId: Long): Boolean

    /**
     * 탈퇴하는 회원의 여행 참여자 [tripMemberIds]가 포함 지출의 결제자나 부담자이거나 송금 관계의 송금인이나 수령인인 발행 정산과,
     * 탈퇴하는 회원이 관리자인 여행 [administeredTripIds]의 준비(`DRAFT`)를 잠급니다.
     * 그중 `COMPLETED`, `CANCELED` 정산에서 탈퇴 회원의 기록을 지우고 `DRAFT`는 논리 삭제합니다. 논리 삭제한 준비의 정산 ID와 여행 ID를 반환합니다.
     *
     * - 잠금: 삭제되지 않은 두 종류의 정산 행을 함께 정산 ID 오름차순으로 잠그고, 잠근 뒤의 상태로 지울 정산을 정합니다.
     *   잠금을 기다리는 동안 확정으로 발행된 준비는 지우지 않습니다.
     * - 삭제: 탈퇴 회원이 송금인이나 수령인인 송금 관계, 탈퇴 회원의 부담액과 정산 결과([SettlementBalance])를 지웁니다.
     *   탈퇴 회원이 결제한 포함 지출과 다른 참여자의 부담액은 남기고, 보관 기간이 지나면 [deleteWithdrawnPayerExpenses]로 지웁니다.
     *   정산 총액([SettlementTotal])과 다른 참여자의 정산 결과는 지우지 않습니다.
     * - 기록: 지운 정산의 `records_deleted_at`이 비어 있으면 [now]로 기록하고 수정 시각을 [now]로 바꿉니다. `IN_PROGRESS` 정산은 바꾸지 않습니다.
     *   논리 삭제한 준비에는 삭제 시각과 수정 시각을 [now]로 기록합니다. 그 준비가 점유한 지출은 호출하는 쪽이 같은 트랜잭션에서 풉니다.
     * - 트랜잭션: 호출하는 쪽의 트랜잭션이 필요합니다. 탈퇴 트랜잭션은 여행과 여행 참여 정보를 바꾸기 전에 불러 정산 행을 먼저 잠급니다.
     * 실행 뒤 영속성 컨텍스트를 비우므로 이후 조회는 DB 값을 읽습니다. [tripMemberIds]가 빈 목록이면 조회하지 않습니다.
     */
    fun deleteWithdrawnMemberRecords(
        tripMemberIds: Collection<Long>,
        administeredTripIds: Collection<Long>,
        now: Instant,
    ): Map<Long, Long>

    /**
     * 정산중(`IN_PROGRESS`) 정산에서 [tripMemberIds]가 송금인이나 수령인이고 상대방도 이미 탈퇴(`WITHDRAWN`)한 송금 관계만 지웁니다.
     * 상대방이 탈퇴하지 않았으면 남기고, 정산 상태와 지출과 부담액 스냅샷은 바꾸지 않습니다.
     * 송금 관계를 지운 정산은 `records_deleted_at`이 비어 있으면 [now]로 기록하고 수정 시각을 [now]로 바꿔, 조회 응답이 일부 기록 삭제를 알리게 합니다.
     * 상대방의 탈퇴 여부는 DB 값으로 판단하므로, 호출하는 쪽이 [tripMemberIds]를 먼저 `WITHDRAWN`으로 바꾼 뒤 같은 트랜잭션에서 부릅니다.
     * 정산 행은 [deleteWithdrawnMemberRecords]가 이미 잠갔습니다. 지운 행 수를 반환하며, 빈 목록이면 조회하지 않습니다.
     */
    fun deleteTransfersBetweenWithdrawnMembers(
        tripMemberIds: Collection<Long>,
        now: Instant,
    ): Int

    /**
     * 탈퇴(`WITHDRAWN`) 참여자의 기록이 남은 삭제되지 않은 정산을 행을 잠그지 않고 정산 ID, 참여자 ID 오름차순으로 조회합니다.
     * `COMPLETED`, `CANCELED` 정산은 모든 탈퇴 참여자를, `IN_PROGRESS` 정산은 탈퇴 시각이 [cutoff] 이하인 참여자만 반환합니다.
     * 결제한 포함 지출만 남은 참여자는 정산 상태와 관계없이 탈퇴 시각이 [cutoff] 이하일 때만 반환합니다.
     * 탈퇴 시각은 회원이면 회원의 탈퇴 시각, 관리자 탈퇴로 탈퇴한 비로그인 참여자면 참여 정보의 수정 시각입니다.
     */
    fun findWithdrawnMemberRecords(cutoff: Instant): List<WithdrawnSettlementRecordResult>

    /**
     * 정산 [settlementId] 하나에서 [tripMemberIds]의 기록을 [deleteWithdrawnMemberRecords]와 같은 범위로 지웁니다.
     * 지운 행이 있을 때만 `records_deleted_at`을 기록하며, 지울 기록이 없으면 정산 행을 바꾸지 않습니다.
     * 호출하는 쪽이 같은 트랜잭션에서 [findSettlementForUpdate]로 행을 잠그고 지울 수 있는 정산인지 확인한 뒤에만 부릅니다.
     */
    fun deleteWithdrawnMemberRecords(
        settlementId: Long,
        tripMemberIds: Collection<Long>,
        now: Instant,
    )

    /**
     * 정산 [settlementId] 하나에서 보관 기간이 지난 탈퇴 회원 [tripMemberIds]가 결제한 포함 지출과 그 지출의 모든 부담액을 지웁니다.
     * 정산 총액과 참여자의 정산 결과는 바꾸지 않습니다. 지운 행이 있을 때만 `records_deleted_at`을 기록합니다.
     * 호출하는 쪽이 같은 트랜잭션에서 [findSettlementForUpdate]로 행을 잠근 뒤에만 부릅니다.
     */
    fun deleteWithdrawnPayerExpenses(
        settlementId: Long,
        tripMemberIds: Collection<Long>,
        now: Instant,
    )
}
