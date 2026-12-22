package com.ject.module.trip.domain

/**
 * 회원이 나갔거나 삭제된 여행의 표시 이름을 정합니다. 내 정산 목록과 내 정산서가 같은 여행을 같은 이름으로 부르게 합니다.
 *
 * 나갔거나 삭제된 여행은 원래 여행 이름 대신 '나간 여행방 N'으로 부릅니다.
 */
object LeftTripNamePolicy {
    private const val NAME_PREFIX = "나간 여행방 "

    /**
     * [trips]는 회원이 참여한 여행 전체입니다. 일부 여행만 넘기면 번호가 달라집니다.
     *
     * 반환값의 키는 여행 ID이고 값은 표시 이름입니다. 참여 중인 여행은 원래 여행 이름이고, 나갔거나 삭제된 여행은
     * 회원이 그 여행을 볼 수 없게 된 시각([MemberTripResult.closedAt])이 빠른 순으로 1부터 번호를 붙이며 시각이 같으면 여행 ID 순입니다.
     */
    fun names(trips: Collection<MemberTripResult>): Map<Long, String> {
        val closedNames =
            trips
                .filter { it.closedAt != null }
                .sortedWith(compareBy<MemberTripResult> { it.closedAt }.thenBy { it.tripId })
                .mapIndexed { index, trip -> trip.tripId to "$NAME_PREFIX${index + 1}" }
                .toMap()
        return trips.associate { it.tripId to (closedNames[it.tripId] ?: it.tripName) }
    }
}
