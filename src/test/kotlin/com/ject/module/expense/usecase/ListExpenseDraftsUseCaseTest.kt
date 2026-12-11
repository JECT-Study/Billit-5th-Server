package com.ject.module.expense.usecase

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.ExpenseDraftSummaryResult
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.expense.domain.SplitType
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

class ListExpenseDraftsUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var listExpenseDraftsUseCase: ListExpenseDraftsUseCase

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

        test("관리자가 목록을 요청해도 본인이 저장한 지출 임시저장본만 마지막 임시 저장 시각의 역순, 같으면 지출 임시저장본 ID의 역순으로 반환한다") {
            // given
            val trip = confirmedTrip()
            val first = saveDraft(trip.tripId, trip.adminMemberId, "점심", savedAt = "2026-11-05T03:00:00Z")
            val latest = saveDraft(trip.tripId, trip.adminMemberId, "저녁", savedAt = "2026-11-05T09:00:00Z")
            val sameTimeLater = saveDraft(trip.tripId, trip.adminMemberId, "간식", savedAt = "2026-11-05T03:00:00Z")
            saveDraft(trip.tripId, trip.memberMemberId, "참여자 지출", savedAt = "2026-11-05T10:00:00Z")

            // when
            val result = listExpenseDraftsUseCase.list(trip.adminMemberId, trip.tripId, page = 0, size = 20)

            // then
            assertSoftly {
                result.items.map { it.expenseDraftId } shouldBe listOf(latest, sameTimeLater, first)
                result.items.first() shouldBe
                    ExpenseDraftSummaryResult(
                        expenseDraftId = latest,
                        tripId = trip.tripId,
                        tripName = "도쿄 여행",
                        name = "저녁",
                        amount = BigDecimal("15.00"),
                        currency = ExpenseCurrency.USD,
                        savedAt = Instant.parse("2026-11-05T09:00:00Z"),
                    )
                result.totalElements shouldBe 3
                result.hasNext shouldBe false
            }
        }

        test("페이지를 나누면 전체 건수와 다음 페이지 여부를 함께 반환하고 마지막 페이지를 넘으면 빈 목록을 반환한다") {
            // given
            val trip = confirmedTrip()
            val oldest = saveDraft(trip.tripId, trip.memberMemberId, "점심", savedAt = "2026-11-05T03:00:00Z")
            saveDraft(trip.tripId, trip.memberMemberId, "저녁", savedAt = "2026-11-05T09:00:00Z")
            saveDraft(trip.tripId, trip.memberMemberId, "간식", savedAt = "2026-11-05T06:00:00Z")

            // when
            val firstPage = listExpenseDraftsUseCase.list(trip.memberMemberId, trip.tripId, page = 0, size = 2)
            val lastPage = listExpenseDraftsUseCase.list(trip.memberMemberId, trip.tripId, page = 1, size = 2)
            val beyond = listExpenseDraftsUseCase.list(trip.memberMemberId, trip.tripId, page = 2, size = 2)

            // then
            assertSoftly {
                firstPage.items.size shouldBe 2
                firstPage.hasNext shouldBe true
                firstPage.totalElements shouldBe 3
                lastPage.items.map { it.expenseDraftId } shouldBe listOf(oldest)
                lastPage.hasNext shouldBe false
                beyond.items shouldBe emptyList()
                beyond.totalElements shouldBe 3
            }
        }

        test("확정 전 여행의 참여자가 목록을 요청하면 거절하지 않고 빈 목록을 반환한다") {
            // given
            val trip = confirmedTrip()
            jdbc.update("UPDATE trip SET status = 'UNCONFIRMED'::trip_status WHERE id = ?", trip.tripId)

            // when
            val result = listExpenseDraftsUseCase.list(trip.memberMemberId, trip.tripId, page = 0, size = 20)

            // then
            assertSoftly {
                result.items shouldBe emptyList()
                result.totalElements shouldBe 0
                result.hasNext shouldBe false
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
        val draft =
            createExpenseDraftUseCase.create(
                memberId,
                tripId,
                UUID.randomUUID(),
                nameOnly(name).copy(currency = ExpenseCurrency.USD, amount = BigDecimal("15.00")),
            )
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
