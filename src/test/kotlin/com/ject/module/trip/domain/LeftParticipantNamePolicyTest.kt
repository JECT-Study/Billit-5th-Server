package com.ject.module.trip.domain

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class LeftParticipantNamePolicyTest :
    FunSpec({
        test("나간 회원은 먼저 나간 순서대로 1부터 번호를 받고 참여 중인 참여자와 비로그인 참여자는 이름을 받지 않는다") {
            // given
            val participants =
                listOf(
                    participant(1, TripMemberStatus.MEMBER, leftAt = null),
                    participant(2, TripMemberStatus.GUEST, leftAt = null),
                    participant(3, TripMemberStatus.LEFT, leftAt = "2026-11-10T00:00:00Z"),
                    participant(4, TripMemberStatus.LEFT, leftAt = "2026-11-09T00:00:00Z"),
                )

            // when
            val names = LeftParticipantNamePolicy.names(participants)

            // then
            names shouldBe mapOf(4L to "나간 회원 1", 3L to "나간 회원 2")
        }

        test("나간 회원이 한 명이어도 '나간 회원 1'이다") {
            // given
            val participants = listOf(participant(7, TripMemberStatus.LEFT, leftAt = "2026-11-09T00:00:00Z"))

            // when
            val names = LeftParticipantNamePolicy.names(participants)

            // then
            names shouldBe mapOf(7L to "나간 회원 1")
        }

        test("나간 시각이 같으면 여행 참여자 ID 순이고 나간 시각을 모르는 회원은 맨 뒤다") {
            // given
            val participants =
                listOf(
                    participant(13, TripMemberStatus.LEFT, leftAt = null),
                    participant(12, TripMemberStatus.LEFT, leftAt = "2026-11-09T00:00:00Z"),
                    participant(11, TripMemberStatus.LEFT, leftAt = "2026-11-09T00:00:00Z"),
                    participant(10, TripMemberStatus.LEFT, leftAt = null),
                )

            // when
            val names = LeftParticipantNamePolicy.names(participants)

            // then
            names shouldBe mapOf(11L to "나간 회원 1", 12L to "나간 회원 2", 10L to "나간 회원 3", 13L to "나간 회원 4")
        }

        test("먼저 나간 회원이 탈퇴해도 뒤에 나간 회원의 번호는 그대로이고 탈퇴한 회원은 이름을 받지 않는다") {
            // given
            val participants =
                listOf(
                    participant(21, TripMemberStatus.WITHDRAWN, leftAt = "2026-11-09T00:00:00Z"),
                    participant(22, TripMemberStatus.LEFT, leftAt = "2026-11-10T00:00:00Z"),
                    participant(23, TripMemberStatus.LEFT, leftAt = "2026-11-11T00:00:00Z"),
                )

            // when
            val names = LeftParticipantNamePolicy.names(participants)

            // then
            names shouldBe mapOf(22L to "나간 회원 2", 23L to "나간 회원 3")
        }

        test("나간 적 없이 탈퇴한 회원은 나간 순서에 세지 않는다") {
            // given
            val participants =
                listOf(
                    participant(31, TripMemberStatus.WITHDRAWN, leftAt = null),
                    participant(32, TripMemberStatus.LEFT, leftAt = "2026-11-10T00:00:00Z"),
                )

            // when
            val names = LeftParticipantNamePolicy.names(participants)

            // then
            names shouldBe mapOf(32L to "나간 회원 1")
        }

        test("다시 참여한 회원은 순서에서 빠져 뒤에 나간 회원의 번호가 당겨진다") {
            // given
            // 41은 먼저 나갔다가 다시 참여해 나간 시각이 지워졌다.
            val participants =
                listOf(
                    participant(41, TripMemberStatus.MEMBER, leftAt = null),
                    participant(42, TripMemberStatus.LEFT, leftAt = "2026-11-10T00:00:00Z"),
                )

            // when
            val names = LeftParticipantNamePolicy.names(participants)

            // then
            names shouldBe mapOf(42L to "나간 회원 1")
        }
    })

private fun participant(
    tripMemberId: Long,
    status: TripMemberStatus,
    leftAt: String?,
) = LeftParticipantNamePolicy.Participant(tripMemberId = tripMemberId, status = status, leftAt = leftAt?.let(Instant::parse))
