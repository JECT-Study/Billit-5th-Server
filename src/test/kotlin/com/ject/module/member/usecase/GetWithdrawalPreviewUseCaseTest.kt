package com.ject.module.member.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.member.domain.WithdrawalPreviewResult
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.util.UUID

class GetWithdrawalPreviewUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var getWithdrawalPreviewUseCase: GetWithdrawalPreviewUseCase

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM transfer WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { jdbc.update("DELETE FROM member WHERE id = ?", it) }
            memberIds.clear()
        }

        test("진행 중인 정산에서 수령을 확인하지 않은 송금 관계만 여행별로 세고, 회원이 관리자인 여행을 함께 반환한다") {
            // given
            val me = createMember("ACTIVE")
            val other = createMember("ACTIVE")
            val third = createMember("ACTIVE")

            val created = createTrip("오사카 여행")
            val myAdmin = addTripMember(created, me, "ADMIN")
            val otherInCreated = addTripMember(created, other, "MEMBER")
            val thirdInCreated = addTripMember(created, third, "MEMBER")
            val inProgress = createSettlement(created, "IN_PROGRESS")
            insertTransfer(created, inProgress, otherInCreated, myAdmin, received = false)
            insertTransfer(created, inProgress, myAdmin, thirdInCreated, received = false)
            insertTransfer(created, inProgress, thirdInCreated, myAdmin, received = true)
            insertTransfer(created, inProgress, otherInCreated, thirdInCreated, received = false)

            val joined = createTrip("도쿄 여행")
            addTripMember(joined, other, "ADMIN")
            val meInJoined = addTripMember(joined, me, "MEMBER")
            val otherInJoined = checkNotNull(findTripMemberId(joined, other))
            insertTransfer(joined, createSettlement(joined, "IN_PROGRESS"), meInJoined, otherInJoined, received = false)
            insertTransfer(joined, createSettlement(joined, "COMPLETED"), meInJoined, otherInJoined, received = false)
            insertTransfer(joined, createSettlement(joined, "CANCELED"), meInJoined, otherInJoined, received = false)

            val settledOnly = createTrip("파리 여행")
            val meInSettled = addTripMember(settledOnly, me, "ADMIN")
            val otherInSettled = addTripMember(settledOnly, other, "MEMBER")
            insertTransfer(settledOnly, createSettlement(settledOnly, "IN_PROGRESS"), meInSettled, otherInSettled, received = true)

            // when
            val result = getWithdrawalPreviewUseCase.get(me)

            // then
            result shouldBe
                WithdrawalPreviewResult(
                    incompleteTrips =
                        listOf(
                            WithdrawalPreviewResult.IncompleteTrip(created, "오사카 여행", 2),
                            WithdrawalPreviewResult.IncompleteTrip(joined, "도쿄 여행", 1),
                        ),
                    affectedCreatedTripIds = listOf(created, settledOnly),
                )
        }

        test("참여한 여행이 없으면 두 목록 모두 비어 있다") {
            // given
            val me = createMember("ACTIVE")

            // when
            val result = getWithdrawalPreviewUseCase.get(me)

            // then
            result shouldBe WithdrawalPreviewResult(incompleteTrips = emptyList(), affectedCreatedTripIds = emptyList())
        }

        test("가입을 마친 회원이 아니면 401이다") {
            // given
            val withdrawn = createMember("WITHDRAWN")

            // when
            val exception = shouldThrow<BusinessException> { getWithdrawalPreviewUseCase.get(withdrawn) }

            // then
            exception.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
        }
    }

    private fun createMember(status: String): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, social_provider_user_id, nickname, status, withdrawn_at, " +
                        "created_at, updated_at) VALUES ('GOOGLE', ?, '여행하는고래', ?::member_status, " +
                        "CASE WHEN ? = 'WITHDRAWN' THEN now() END, now(), now()) RETURNING id",
                    Long::class.java,
                    UUID.randomUUID().toString(),
                    status,
                    status,
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun createTrip(name: String): Long {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES (?, '2026-11-05', '2026-11-07', 'JP', 'JPY', 4, 'CONFIRMED', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    name,
                    key.toString().replace("-", "").take(20),
                    key,
                ),
            )
        tripIds.add(tripId)
        return tripId
    }

    private fun addTripMember(
        tripId: Long,
        memberId: Long,
        role: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?::trip_member_role, 'MEMBER', now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                memberId,
                "회원$memberId",
                role,
            ),
        )

    private fun findTripMemberId(
        tripId: Long,
        memberId: Long,
    ): Long? = jdbc.queryForObject("SELECT id FROM trip_member WHERE trip_id = ? AND member_id = ?", Long::class.java, tripId, memberId)

    private fun createSettlement(
        tripId: Long,
        status: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, status, settlement_method, settlement_currency, created_at, updated_at) " +
                    "VALUES (?, ?::settlement_status, 'SINGLE_CURRENCY', 'KRW', now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                status,
            ),
        )

    private fun insertTransfer(
        tripId: Long,
        settlementId: Long,
        sender: Long,
        receiver: Long,
        received: Boolean,
    ) {
        jdbc.update(
            "INSERT INTO transfer (settlement_id, trip_id, sender_trip_member_id, receiver_trip_member_id, currency, amount, " +
                "received_at, created_at, updated_at) VALUES (?, ?, ?, ?, 'KRW', 100, CASE WHEN ? THEN now() END, now(), now())",
            settlementId,
            tripId,
            sender,
            receiver,
            received,
        )
    }
}
