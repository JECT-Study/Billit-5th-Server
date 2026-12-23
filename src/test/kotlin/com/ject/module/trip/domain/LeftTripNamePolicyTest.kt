package com.ject.module.trip.domain

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.time.LocalDate

class LeftTripNamePolicyTest :
    FunSpec({
        fun trip(
            tripId: Long,
            leftAt: Instant? = null,
            tripDeletedAt: Instant? = null,
        ) = MemberTripResult(
            tripId = tripId,
            tripMemberId = tripId * 10,
            tripName = "여행 $tripId",
            startDate = LocalDate.parse("2026-11-01"),
            endDate = LocalDate.parse("2026-11-04"),
            leftAt = leftAt,
            tripDeletedAt = tripDeletedAt,
        )

        fun at(hour: Long): Instant = Instant.parse("2026-11-10T00:00:00Z").plusSeconds(hour * 3600)

        test("정산서가 있는 여행만 나간 여행과 삭제된 여행으로 나눠, 나간 시각이나 삭제 시각과 첫 발행 시각 중 늦은 순서로 번호를 붙인다") {
            // given
            val trips =
                listOf(
                    trip(1),
                    // 정산서가 없어 번호를 세지 않습니다.
                    trip(2, leftAt = at(1)),
                    trip(3, leftAt = at(2)),
                    // 나간 뒤 첫 정산서가 생겼으므로 정산서가 생긴 시각으로 셉니다.
                    trip(4, leftAt = at(1)),
                    // 먼저 나간 뒤 삭제됐으면 나간 여행입니다.
                    trip(5, leftAt = at(4), tripDeletedAt = at(9)),
                    trip(6, tripDeletedAt = at(5)),
                    trip(7, tripDeletedAt = at(3)),
                    // 시각이 같으면 여행 ID 순입니다.
                    trip(9, leftAt = at(6)),
                    trip(8, leftAt = at(6)),
                )
            val firstIssuedAt = listOf(1L, 3L, 5L, 6L, 7L, 8L, 9L).associateWith { at(0) } + (4L to at(3))

            // when
            val names = LeftTripNamePolicy.names(trips, firstIssuedAt)

            // then
            names shouldBe
                mapOf(
                    1L to "여행 1",
                    2L to "여행 2",
                    3L to "나간 여행방 1",
                    4L to "나간 여행방 2",
                    5L to "나간 여행방 3",
                    6L to "삭제된 여행방 2",
                    7L to "삭제된 여행방 1",
                    8L to "나간 여행방 4",
                    9L to "나간 여행방 5",
                )
        }

        test("나간 시각과 삭제 시각이 같으면 나간 여행이다") {
            val names = LeftTripNamePolicy.names(listOf(trip(1, leftAt = at(1), tripDeletedAt = at(1))), mapOf(1L to at(0)))

            names shouldBe mapOf(1L to "나간 여행방 1")
        }

        test("삭제된 뒤 나간 기록이 있는 여행은 삭제된 여행이다") {
            val names = LeftTripNamePolicy.names(listOf(trip(1, leftAt = at(5), tripDeletedAt = at(2))), mapOf(1L to at(0)))

            names shouldBe mapOf(1L to "삭제된 여행방 1")
        }

        test("첫 발행 시각을 조회할 여행은 회원이 나갔거나 삭제된 여행뿐이다") {
            // given
            val trips =
                listOf(
                    trip(1),
                    trip(2, leftAt = at(1)),
                    trip(3, tripDeletedAt = at(1)),
                    trip(4, leftAt = at(1), tripDeletedAt = at(2)),
                )

            // when
            val tripMemberIds = LeftTripNamePolicy.closedTripMemberIds(trips)

            // then
            tripMemberIds shouldBe listOf(20L, 30L, 40L)
        }
    })
