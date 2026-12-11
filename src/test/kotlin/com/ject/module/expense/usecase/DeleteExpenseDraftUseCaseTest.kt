package com.ject.module.expense.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.expense.domain.SplitType
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.util.UUID

class DeleteExpenseDraftUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var deleteExpenseDraftUseCase: DeleteExpenseDraftUseCase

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

        test("본인 지출 임시저장본을 지우면 행과 고유키를 함께 지운다") {
            // given
            val trip = confirmedTrip()
            val idempotencyKey = UUID.randomUUID()
            val created = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, idempotencyKey, nameOnly("식사"))

            // when
            deleteExpenseDraftUseCase.delete(trip.memberMemberId, trip.tripId, created.expenseDraftId)

            // then
            checkNotNull(
                jdbc.queryForObject("SELECT count(*) FROM expense_draft WHERE idempotency_key = ?", Long::class.java, idempotencyKey),
            ) shouldBe 0
        }

        test("이미 지운 지출 임시저장본을 다시 지우면 404로 거절한다") {
            // given
            val trip = confirmedTrip()
            val created = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))
            deleteExpenseDraftUseCase.delete(trip.memberMemberId, trip.tripId, created.expenseDraftId)

            // when
            val exception =
                shouldThrow<BusinessException> {
                    deleteExpenseDraftUseCase.delete(
                        trip.memberMemberId,
                        trip.tripId,
                        created.expenseDraftId,
                    )
                }

            // then
            exception.errorCode shouldBe CommonErrorCode.NOT_FOUND
        }

        test("다른 참여자의 지출 임시저장본을 지우면 관리자여도 404로 거절하고 행을 남긴다") {
            // given
            val trip = confirmedTrip()
            val created = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))

            // when
            val exception =
                shouldThrow<BusinessException> { deleteExpenseDraftUseCase.delete(trip.adminMemberId, trip.tripId, created.expenseDraftId) }

            // then
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.NOT_FOUND
                countDrafts(trip.tripId) shouldBe 1
            }
        }

        test("다른 여행의 경로로 지우면 404로, 여행에 참여 중이 아닌 회원이 지우면 403으로 거절하고 행을 남긴다") {
            // given
            val trip = confirmedTrip()
            val otherTrip = confirmedTrip()
            addTripMember(otherTrip.tripId, trip.memberMemberId, "하준", "MEMBER")
            val created = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))

            // when
            val otherTripPath =
                shouldThrow<BusinessException> {
                    deleteExpenseDraftUseCase.delete(
                        trip.memberMemberId,
                        otherTrip.tripId,
                        created.expenseDraftId,
                    )
                }
            val outsider =
                shouldThrow<BusinessException> {
                    deleteExpenseDraftUseCase.delete(
                        otherTrip.adminMemberId,
                        trip.tripId,
                        created.expenseDraftId,
                    )
                }

            // then
            assertSoftly {
                otherTripPath.errorCode shouldBe CommonErrorCode.NOT_FOUND
                outsider.errorCode shouldBe CommonErrorCode.FORBIDDEN
                countDrafts(trip.tripId) shouldBe 1
            }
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

    private fun countDrafts(tripId: Long): Long =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM expense_draft WHERE trip_id = ?", Long::class.java, tripId))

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
