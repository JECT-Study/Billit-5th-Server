package com.ject.module.trip.infra.persistence.jpa

import com.ject.module.trip.domain.MemberTripResult
import com.ject.module.trip.domain.TripMember
import com.ject.module.trip.domain.TripMemberStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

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

    fun countByTripIdAndStatusIn(
        tripId: Long,
        statuses: Collection<TripMemberStatus>,
    ): Long
}
