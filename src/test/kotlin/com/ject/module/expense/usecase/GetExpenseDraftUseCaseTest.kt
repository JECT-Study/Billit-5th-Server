package com.ject.module.expense.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseDraftItem
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.expense.domain.SplitType
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.util.UUID

class GetExpenseDraftUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var getExpenseDraftUseCase: GetExpenseDraftUseCase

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

        test("저장한 결제자와 부담자가 여행을 나갔어도 저장한 참여자 ID와 품목을 받은 순서대로 반환한다") {
            // given
            val trip = confirmedTrip()
            val leaverMemberId = createMember()
            val leaverId = addTripMember(trip.tripId, leaverMemberId, "하준", "MEMBER")
            val created =
                createExpenseDraftUseCase.create(
                    trip.memberMemberId,
                    trip.tripId,
                    UUID.randomUUID(),
                    nameOnly("식사").copy(
                        payerTripMemberId = leaverId,
                        tripMemberIds = listOf(leaverId, trip.memberId),
                        items =
                            listOf(
                                ExpenseDraftItem("맥주", BigDecimal("10.00"), null, listOf(leaverId)),
                                ExpenseDraftItem("안주", null, null, emptyList()),
                            ),
                    ),
                )
            jdbc.update("UPDATE trip_member SET status = 'LEFT', left_at = now() WHERE id = ?", leaverId)

            // when
            val result = getExpenseDraftUseCase.get(trip.memberMemberId, trip.tripId, created.expenseDraftId)

            // then
            assertSoftly {
                result shouldBe created
                result.payerTripMemberId shouldBe leaverId
                result.tripMemberIds shouldBe listOf(leaverId, trip.memberId)
                result.items.map { it.name } shouldBe listOf("맥주", "안주")
            }
        }

        test("다른 참여자의 지출 임시저장본을 조회하면 관리자여도 지출 임시저장본이 있는지 알리지 않고 404로 거절한다") {
            // given
            val trip = confirmedTrip()
            val created = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))

            // when
            val exception =
                shouldThrow<BusinessException> { getExpenseDraftUseCase.get(trip.adminMemberId, trip.tripId, created.expenseDraftId) }

            // then
            exception.errorCode shouldBe CommonErrorCode.NOT_FOUND
        }

        test("다른 여행의 경로로 지출 임시저장본을 조회하면 404로 거절한다") {
            // given
            val trip = confirmedTrip()
            val otherTrip = confirmedTrip()
            addTripMember(otherTrip.tripId, trip.memberMemberId, "하준", "MEMBER")
            val created = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))

            // when
            val exception =
                shouldThrow<BusinessException> { getExpenseDraftUseCase.get(trip.memberMemberId, otherTrip.tripId, created.expenseDraftId) }

            // then
            exception.errorCode shouldBe CommonErrorCode.NOT_FOUND
        }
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
