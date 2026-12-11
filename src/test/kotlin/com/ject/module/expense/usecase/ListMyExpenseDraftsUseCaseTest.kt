package com.ject.module.expense.usecase

import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.expense.domain.SplitType
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.util.UUID

class ListMyExpenseDraftsUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var listMyExpenseDraftsUseCase: ListMyExpenseDraftsUseCase

    @Autowired
    private lateinit var createExpenseDraftUseCase: CreateExpenseDraftUseCase

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM expense_draft WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id -> jdbc.update("DELETE FROM member WHERE id = ?", id) }
            memberIds.clear()
        }

        test("여러 여행의 지출 임시저장본을 최근에 만든 여행부터 여행별로 이어서, 같은 여행 안에서는 마지막 임시 저장 시각의 역순으로 반환한다") {
            // given
            val olderTrip = confirmedTrip(createdAt = "2026-10-01T00:00:00Z")
            val newerTrip = confirmedTrip(createdAt = "2026-10-20T00:00:00Z")
            val memberId = olderTrip.memberMemberId
            addTripMember(newerTrip.tripId, memberId, "하준", "MEMBER")
            val olderTripLatest = saveDraft(olderTrip.tripId, memberId, "렌터카", savedAt = "2026-11-12T09:30:00Z")
            val newerTripEarly = saveDraft(newerTrip.tripId, memberId, "식사", savedAt = "2026-11-05T03:00:00Z")
            val newerTripLate = saveDraft(newerTrip.tripId, memberId, "저녁 식사", savedAt = "2026-11-05T04:10:00Z")

            // when
            val result = listMyExpenseDraftsUseCase.list(memberId, page = 0, size = 20)

            // then
            assertSoftly {
                result.items.map { it.expenseDraftId } shouldBe listOf(newerTripLate, newerTripEarly, olderTripLatest)
                result.items.map { it.tripId } shouldBe listOf(newerTrip.tripId, newerTrip.tripId, olderTrip.tripId)
                result.totalElements shouldBe 3
                result.hasNext shouldBe false
            }
        }

        test("여행을 만든 시각이 같으면 여행 ID가 큰 여행을, 임시 저장 시각이 같으면 지출 임시저장본 ID가 큰 지출 임시저장본을 먼저 반환한다") {
            // given
            val firstTrip = confirmedTrip(createdAt = "2026-10-01T00:00:00Z")
            val secondTrip = confirmedTrip(createdAt = "2026-10-01T00:00:00Z")
            val memberId = firstTrip.memberMemberId
            addTripMember(secondTrip.tripId, memberId, "하준", "MEMBER")
            val firstTripDraft = saveDraft(firstTrip.tripId, memberId, "렌터카", savedAt = "2026-11-12T09:30:00Z")
            val secondTripEarlier = saveDraft(secondTrip.tripId, memberId, "식사", savedAt = "2026-11-05T03:00:00Z")
            val secondTripLater = saveDraft(secondTrip.tripId, memberId, "저녁 식사", savedAt = "2026-11-05T03:00:00Z")

            // when
            val result = listMyExpenseDraftsUseCase.list(memberId, page = 0, size = 20)

            // then
            result.items.map { it.expenseDraftId } shouldBe listOf(secondTripLater, secondTripEarlier, firstTripDraft)
        }

        test("나간 여행, 삭제된 여행과 다른 회원의 지출 임시저장본은 목록과 전체 건수에 넣지 않는다") {
            // given
            val activeTrip = confirmedTrip()
            val leftTrip = confirmedTrip()
            val deletedTrip = confirmedTrip()
            val memberId = activeTrip.memberMemberId
            val leftTripMemberId = addTripMember(leftTrip.tripId, memberId, "하준", "MEMBER")
            addTripMember(deletedTrip.tripId, memberId, "하준", "MEMBER")
            val kept = saveDraft(activeTrip.tripId, memberId, "식사", savedAt = "2026-11-05T03:00:00Z")
            saveDraft(activeTrip.tripId, activeTrip.adminMemberId, "관리자 지출", savedAt = "2026-11-05T03:00:00Z")
            saveDraft(leftTrip.tripId, memberId, "나간 여행 지출", savedAt = "2026-11-05T03:00:00Z")
            saveDraft(deletedTrip.tripId, memberId, "삭제된 여행 지출", savedAt = "2026-11-05T03:00:00Z")
            // 나가기와 삭제는 지출 임시저장본을 함께 지우므로, 남아 있어도 목록이 거르는지 보도록 상태만 직접 바꿉니다.
            jdbc.update("UPDATE trip_member SET status = 'LEFT', left_at = now() WHERE id = ?", leftTripMemberId)
            jdbc.update("UPDATE trip SET deleted_at = now() WHERE id = ?", deletedTrip.tripId)

            // when
            val result = listMyExpenseDraftsUseCase.list(memberId, page = 0, size = 20)

            // then
            assertSoftly {
                result.items.map { it.expenseDraftId } shouldBe listOf(kept)
                result.totalElements shouldBe 1
            }
        }
    }

    /** [memberId]의 지출 임시저장본을 저장하고 마지막 임시 저장 시각을 [savedAt]으로 맞춥니다. */
    private fun saveDraft(
        tripId: Long,
        memberId: Long,
        name: String,
        savedAt: String,
    ): Long {
        val draft = createExpenseDraftUseCase.create(memberId, tripId, UUID.randomUUID(), nameOnly(name))
        jdbc.update("UPDATE expense_draft SET updated_at = ?::timestamptz WHERE id = ?", savedAt, draft.expenseDraftId)
        return draft.expenseDraftId
    }

    private fun nameOnly(name: String): SaveExpenseDraftCommand =
        SaveExpenseDraftCommand(
            name = name,
            splitType = SplitType.EQUAL,
            currency = null,
            paidDate = null,
            paymentMethod = null,
            payerTripMemberId = null,
            amount = null,
            discountAmount = null,
            exchangeRate = null,
            exchangeRateSource = null,
            exchangeRateProvider = null,
            exchangeRateBaseDate = null,
            tripMemberIds = emptyList(),
            items = emptyList(),
        )

    private fun confirmedTrip(createdAt: String = "2026-11-01T00:00:00Z"): TripFixture {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 4, 'CONFIRMED'::trip_status, ?, ?, " +
                        "?::timestamptz, ?::timestamptz) RETURNING id",
                    Long::class.java,
                    key.toString().replace("-", "").take(20),
                    key,
                    createdAt,
                    createdAt,
                ),
            )
        tripIds.add(tripId)
        val adminMemberId = createMember()
        val memberMemberId = createMember()
        return TripFixture(
            tripId = tripId,
            adminMemberId = adminMemberId,
            adminId = addTripMember(tripId, adminMemberId, "민지", "ADMIN"),
            memberMemberId = memberMemberId,
            memberId = addTripMember(tripId, memberMemberId, "지훈", "MEMBER"),
        )
    }

    private fun createMember(): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, created_at, updated_at) VALUES ('GOOGLE', 'ACTIVE', now(), now()) RETURNING id",
                    Long::class.java,
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun addTripMember(
        tripId: Long,
        memberId: Long,
        tripNickname: String,
        role: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?::trip_member_role, 'MEMBER'::trip_member_status, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                memberId,
                tripNickname,
                role,
            ),
        )

    private data class TripFixture(
        val tripId: Long,
        val adminMemberId: Long,
        val adminId: Long,
        val memberMemberId: Long,
        val memberId: Long,
    )
}
