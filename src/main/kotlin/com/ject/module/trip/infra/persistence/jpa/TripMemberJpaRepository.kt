package com.ject.module.trip.infra.persistence.jpa

import com.ject.module.trip.domain.MemberTripResult
import com.ject.module.trip.domain.TripMember
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface TripMemberJpaRepository : JpaRepository<TripMember, Long> {
    fun findByTripId(tripId: Long): List<TripMember>

    fun findByTripIdAndMemberId(
        tripId: Long,
        memberId: Long,
    ): TripMember?

    @Query(
        """
        SELECT new com.ject.module.trip.domain.MemberTripResult(t.id, tm.id, t.name, t.startDate, t.endDate)
        FROM TripMember tm
        JOIN Trip t ON t.id = tm.tripId
        WHERE tm.memberId = :memberId
        """,
    )
    fun findMemberTrips(
        @Param("memberId") memberId: Long,
    ): List<MemberTripResult>

    @Query(
        """
        SELECT tm.tripId
        FROM TripMember tm
        JOIN Trip t ON t.id = tm.tripId
        WHERE tm.memberId = :memberId AND tm.role = :adminRole AND t.deletedAt IS NULL
        """,
    )
    fun findAdministeredTripIds(
        @Param("memberId") memberId: Long,
        @Param("adminRole") adminRole: TripMemberRole,
    ): List<Long>

    fun countByTripIdAndStatusIn(
        tripId: Long,
        statuses: Collection<TripMemberStatus>,
    ): Long

    @Modifying(clearAutomatically = true)
    @Query(
        """
        UPDATE TripMember tm
        SET tm.status = :withdrawnStatus,
            tm.tripNickname = NULL,
            tm.updatedAt = :withdrawnAt
        WHERE tm.memberId = :memberId
          AND tm.status IN :activeStatuses
        """,
    )
    fun withdrawMember(
        @Param("memberId") memberId: Long,
        @Param("activeStatuses") activeStatuses: Collection<TripMemberStatus>,
        @Param("withdrawnStatus") withdrawnStatus: TripMemberStatus,
        @Param("withdrawnAt") withdrawnAt: Instant,
    ): Int
}
