package com.ject.module.trip.infra.persistence.jpa

import com.ject.module.trip.domain.IdempotentTripResult
import com.ject.module.trip.domain.Trip
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface TripJpaRepository : JpaRepository<Trip, Long> {
    /** 삭제된 여행도 조회합니다. 여행당 관리자는 한 명이므로 여행 하나에 한 행만 나옵니다. */
    @Query(
        """
        SELECT new com.ject.module.trip.domain.IdempotentTripResult(
            t.id,
            t.name,
            t.countryCode,
            t.customCountryName,
            t.startDate,
            t.endDate,
            t.baseCurrency,
            t.memberCapacity,
            t.status,
            t.deletedAt,
            a.memberId,
            (SELECT count(m) FROM TripMember m WHERE m.tripId = t.id AND m.status IN :registeredStatuses)
        )
        FROM Trip t
        LEFT JOIN TripMember a ON a.tripId = t.id AND a.role = :adminRole
        WHERE t.idempotencyKey = :idempotencyKey
        """,
    )
    fun findIdempotentTrip(
        @Param("idempotencyKey") idempotencyKey: UUID,
        @Param("adminRole") adminRole: TripMemberRole,
        @Param("registeredStatuses") registeredStatuses: Collection<TripMemberStatus>,
    ): IdempotentTripResult?

    fun findByIdAndDeletedAtIsNull(id: Long): Trip?

    fun findByInviteCodeAndDeletedAtIsNull(inviteCode: String): Trip?

    /** 같은 조건의 여행 행을 `SELECT ... FOR UPDATE` 계열 잠금으로 조회합니다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM Trip t WHERE t.inviteCode = :inviteCode AND t.deletedAt IS NULL")
    fun findByInviteCodeAndDeletedAtIsNullForUpdate(
        @Param("inviteCode") inviteCode: String,
    ): Trip?

    /** 같은 조건의 여행 행을 `SELECT ... FOR UPDATE` 계열 잠금으로 조회합니다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM Trip t WHERE t.id = :id AND t.deletedAt IS NULL")
    fun findByIdAndDeletedAtIsNullForUpdate(
        @Param("id") id: Long,
    ): Trip?

    /** 같은 조건의 여행 행을 `SELECT ... FOR SHARE`로 조회합니다. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT t FROM Trip t WHERE t.id = :id AND t.deletedAt IS NULL")
    fun findByIdAndDeletedAtIsNullForShare(
        @Param("id") id: Long,
    ): Trip?

    /** 벌크 UPDATE는 Auditing을 거치지 않으므로 수정 시각도 이 쿼리에서 바꿉니다. */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Trip t SET t.deletedAt = :now, t.updatedAt = :now WHERE t.id IN :ids AND t.deletedAt IS NULL")
    fun markDeleted(
        @Param("ids") ids: Collection<Long>,
        @Param("now") now: Instant,
    ): Int

    /** 이 트랜잭션의 `lock_timeout`을 [value]로 바꾸고 바뀐 값을 반환합니다. 트랜잭션이 끝나면 원래 값으로 돌아갑니다. */
    @Query("SELECT set_config('lock_timeout', :value, true)", nativeQuery = true)
    fun setLocalLockTimeout(
        @Param("value") value: String,
    ): String

    @Query("SELECT current_setting('lock_timeout')", nativeQuery = true)
    fun findLockTimeout(): String

    /** 처음 지운 시각을 남기도록 비어 있을 때만 [now]를 기록합니다. 벌크 UPDATE는 Auditing을 거치지 않으므로 수정 시각도 이 쿼리에서 바꿉니다. */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Trip t SET t.recordsDeletedAt = COALESCE(t.recordsDeletedAt, :now), t.updatedAt = :now WHERE t.id = :id")
    fun recordRecordsDeleted(
        @Param("id") id: Long,
        @Param("now") now: Instant,
    ): Int
}
