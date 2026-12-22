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

        test("참여 중인 여행은 원래 이름이고, 나갔거나 삭제된 여행은 볼 수 없게 된 시각이 빠른 순으로 '나간 여행방 N'이다") {
            // given
            val t1 = Instant.parse("2026-11-10T00:00:00Z")
            val t2 = Instant.parse("2026-11-11T00:00:00Z")
            val t3 = Instant.parse("2026-11-12T00:00:00Z")
            val trips =
                listOf(
                    trip(1),
                    // 나간 뒤 여행이 삭제됐으면 더 이른 나간 시각으로 셉니다.
                    trip(2, leftAt = t1, tripDeletedAt = t3),
                    trip(3, tripDeletedAt = t2),
                    // 시각이 같으면 여행 ID 순입니다.
                    trip(5, leftAt = t3),
                    trip(4, leftAt = t3),
                )

            // when
            val names = LeftTripNamePolicy.names(trips)

            // then
            names shouldBe
                mapOf(
                    1L to "여행 1",
                    2L to "나간 여행방 1",
                    3L to "나간 여행방 2",
                    4L to "나간 여행방 3",
                    5L to "나간 여행방 4",
                )
        }
    })
