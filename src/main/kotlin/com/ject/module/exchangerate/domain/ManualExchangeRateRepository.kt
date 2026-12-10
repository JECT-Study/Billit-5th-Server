package com.ject.module.exchangerate.domain

import java.time.Instant
import java.time.LocalDate

interface ManualExchangeRateRepository {
    /**
     * 개인 환율을 저장하고 저장한 기록을 반환합니다.
     *
     * - 같은 여행에서 같은 등록자가 같은 통화, 환전 날짜, 환전 수단과 환율의 기록을 이미 저장했으면 `uq_manual_exchange_rate_record` 위반으로 판단해
     *   [com.ject.global.error.BusinessException]으로 `EXCHANGE_RATE_DUPLICATED`를 던집니다. 다른 DB 오류는 그대로 던집니다.
     * - 트랜잭션: 저장하고 바로 flush하므로 호출하는 쪽이 트랜잭션을 열지 않아도 됩니다.
     */
    fun save(manualExchangeRate: ManualExchangeRate): ManualExchangeRate

    /**
     * 지출 저장이 직접 입력한 환율을 개인 환율로 자동 저장할 때 씁니다. 등록자가 이 여행에 같은 통화로 등록한 기록 중 기본 환율을 정하는 기록의 환율이
     * [manualExchangeRate]의 환율과 같지 않을 때만 [manualExchangeRate]를 저장합니다.
     * 기본 환율을 정하는 기록은 환전 날짜가 [manualExchangeRate]의 환전 날짜와 같은 기록 중 등록 시각이 가장 늦은 기록이고, 같으면 ID가 큰 기록입니다.
     * 환전 날짜가 같은 기록이 없으면 같은 통화의 모든 기록 중 같은 기준으로 고른 기록입니다.
     *
     * - 기록이 하나도 없으면 저장합니다. 환율은 자릿수가 달라도 값이 같으면 같은 환율입니다.
     * - 기본 환율을 정하는 기록이 아닌 기록과 환율이 같아도 그 기록과 다르면 저장합니다.
     * - 같은 통화, 환전 날짜, 환전 수단과 환율의 기록이 이미 있으면(`uq_manual_exchange_rate_record`) 오류 없이 저장하지 않습니다.
     * - 등록 시각과 수정 시각에는 [now]를 씁니다. 판단과 저장을 SQL 한 번으로 실행하므로 동시에 호출하면 둘 다 기본 환율을 정하는 기록과 다르다고 판단해 저장할 수 있습니다.
     * - 트랜잭션: 지출을 저장하는 트랜잭션에 참여해야 하므로 호출하는 쪽이 트랜잭션을 열어야 합니다. 트랜잭션 없이 호출하면 실패합니다.
     *
     * @return 기록을 저장했으면 `true`, 저장하지 않았으면 `false`
     */
    fun saveIfRateDiffersFromDefault(
        manualExchangeRate: ManualExchangeRate,
        now: Instant,
    ): Boolean

    /**
     * 등록자가 여행에 등록한 기록을 [currency]와 [exchangeDate]로 걸러(null이면 그 조건을 적용하지 않음) 환전 날짜의 역순, 같으면 최초 등록 시각의 역순,
     * 그것도 같으면 ID의 역순으로 [page]번째 페이지(0부터)에서 [size]개 조회합니다.
     *
     * 시작 위치(`page * size`)가 Int 범위를 넘으면 조회할 수 없으므로 [countRecords]로 확인한 뒤 호출합니다.
     */
    fun findRecords(
        tripId: Long,
        createdByTripMemberId: Long,
        currency: ExchangeCurrency?,
        exchangeDate: LocalDate?,
        page: Int,
        size: Int,
    ): List<ManualExchangeRate>

    /** 등록자가 여행에 등록한 기록 중 [currency]와 [exchangeDate](null이면 그 조건을 적용하지 않음)에 해당하는 기록의 전체 수입니다. */
    fun countRecords(
        tripId: Long,
        createdByTripMemberId: Long,
        currency: ExchangeCurrency?,
        exchangeDate: LocalDate?,
    ): Long

    /**
     * 기록 ID, 여행과 등록자가 모두 같은 기록을 지우고 지웠는지 반환합니다.
     *
     * - 조건에 맞는 기록이 없으면 `false`입니다. 기록이 없는 경우와 다른 등록자의 기록인 경우를 구분하지 않습니다.
     * - 트랜잭션: 삭제 한 문장을 단독 트랜잭션으로 실행하므로 호출하는 쪽이 트랜잭션을 열지 않아도 됩니다.
     *   같은 기록을 동시에 삭제하면 한 요청만 `true`를 받습니다.
     */
    fun deleteRecord(
        id: Long,
        tripId: Long,
        createdByTripMemberId: Long,
    ): Boolean

    /**
     * [createdByTripMemberIds]의 여행 참여자가 등록한 기록을 모두 지우고 지운 수를 반환합니다. 회원 탈퇴에서 그 회원의 개인 환율을 지울 때 씁니다.
     *
     * - 다른 테이블은 개인 환율 기록을 참조하지 않으므로 지출 기록에 영향을 주지 않습니다. DB 오류는 그대로 던집니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다.
     */
    fun deleteRecordsByCreators(createdByTripMemberIds: Collection<Long>): Int

    /**
     * 관리자가 탈퇴했고 그 회원의 탈퇴 시각이 [cutoff] 이하인 여행의 기록을 모두 지우고 지운 수를 반환합니다. 관리자가 탈퇴한 여행의 보관 기간이 끝났을 때 씁니다.
     *
     * - 트랜잭션: 호출하는 쪽이 엽니다.
     */
    fun deleteExpiredWithdrawnAdminTripRecords(cutoff: Instant): Int
}
