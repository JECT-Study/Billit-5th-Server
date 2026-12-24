package com.ject.module.trip.domain

import java.time.Instant

/**
 * 회원이 나갔거나 삭제된 여행의 표시 이름을 정합니다. 내 정산 목록, 내 정산서와 탈퇴 영향 조회가 같은 여행을 같은 이름으로 부르게 합니다.
 *
 * 회원이 직접 나간 여행은 '나간 여행방 N', 회원이 나가기 전에 삭제된 여행은 '삭제된 여행방 N'으로 부르고 번호는 종류별로 따로 셉니다.
 * 기준은 정책서의 [나간 여행방과 삭제된 여행방 이름](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/settlement.md#나간-여행방과-삭제된-여행방-이름)입니다.
 */
object LeftTripNamePolicy {
    private const val LEFT_NAME_PREFIX = "나간 여행방 "
    private const val DELETED_NAME_PREFIX = "삭제된 여행방 "

    /**
     * [trips]는 회원이 참여한 여행 전체이고, [firstIssuedAt]은 여행 ID별로 회원이 포함된 첫 발행 정산의 발행 시각입니다. 일부 여행만 넘기면 번호가 달라집니다.
     * [firstIssuedAt]에는 [closedTripMemberIds]의 여행만 있으면 되며, 다른 여행의 발행 시각은 쓰지 않습니다.
     *
     * 반환값의 키는 여행 ID이고 값은 표시 이름입니다.
     * - 참여 중인 여행과 회원이 포함된 발행 정산이 없는 여행은 원래 여행 이름입니다.
     * - 번호는 나간 시각이나 삭제 시각과 첫 발행 시각 중 늦은 시각, 곧 두 조건이 모두 맞은 시각이 빠른 순으로 1부터 붙이며 시각이 같으면 여행 ID 순입니다.
     */
    fun names(
        trips: Collection<MemberTripResult>,
        firstIssuedAt: Map<Long, Instant>,
    ): Map<Long, String> {
        val numbered =
            trips
                .mapNotNull { trip ->
                    val closed = closedEvent(trip) ?: return@mapNotNull null
                    val issuedAt = firstIssuedAt[trip.tripId] ?: return@mapNotNull null
                    NumberedTrip(trip.tripId, closed.prefix, maxOf(closed.at, issuedAt))
                }.groupBy { it.prefix }
                .flatMap { (prefix, group) ->
                    group
                        .sortedWith(compareBy<NumberedTrip> { it.numberedAt }.thenBy { it.tripId })
                        .mapIndexed { index, trip -> trip.tripId to "$prefix${index + 1}" }
                }.toMap()
        return trips.associate { it.tripId to (numbered[it.tripId] ?: it.tripName) }
    }

    /** [trips] 중 회원이 나갔거나 삭제돼 이름에 번호를 붙일 수 있는 여행의 참여자 ID입니다. 첫 발행 시각은 이 여행만 조회하면 됩니다. */
    fun closedTripMemberIds(trips: Collection<MemberTripResult>): List<Long> =
        trips.filter { closedEvent(it) != null }.map { it.tripMemberId }

    /** 먼저 일어난 일을 기준으로 이름의 앞부분과 그 시각을 정합니다. 나간 시각과 삭제 시각이 같으면 나간 것으로 봅니다. */
    private fun closedEvent(trip: MemberTripResult): ClosedEvent? {
        val leftAt = trip.leftAt
        val deletedAt = trip.tripDeletedAt
        return when {
            leftAt != null && (deletedAt == null || !leftAt.isAfter(deletedAt)) -> ClosedEvent(LEFT_NAME_PREFIX, leftAt)
            deletedAt != null -> ClosedEvent(DELETED_NAME_PREFIX, deletedAt)
            else -> null
        }
    }

    /** 회원이 여행을 볼 수 없게 된 일입니다. [prefix]는 표시 이름의 앞부분이고 [at]은 그 일이 일어난 시각입니다. */
    private data class ClosedEvent(
        val prefix: String,
        val at: Instant,
    )

    private data class NumberedTrip(
        val tripId: Long,
        val prefix: String,
        val numberedAt: Instant,
    )
}
