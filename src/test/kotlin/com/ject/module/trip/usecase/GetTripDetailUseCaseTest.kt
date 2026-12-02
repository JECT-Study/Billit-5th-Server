package com.ject.module.trip.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.usecase.DeleteExpenseUseCase
import com.ject.module.trip.domain.TripDetailResult
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.util.UUID

class GetTripDetailUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var getTripDetailUseCase: GetTripDetailUseCase

    @Autowired
    private lateinit var deleteExpenseUseCase: DeleteExpenseUseCase

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM expense_share_amount WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id -> jdbc.update("DELETE FROM member WHERE id = ?", id) }
            memberIds.clear()
        }

        test("참여자는 관리자, 로그인 참여자, 비로그인 참여자, 나간 회원, 탈퇴 회원 순이고 탈퇴 회원은 먼저 탈퇴한 순서로 '탈퇴한 사용자 N'이 된다") {
            // given
            val adminId = createMember()
            val laterJoinedId = createMember()
            val earlierJoinedId = createMember()
            val laterLeftId = createMember()
            val earlierLeftId = createMember()
            val laterWithdrawnId = createMember(status = "WITHDRAWN", withdrawnAt = "2026-11-12T00:00:00Z")
            val earlierWithdrawnId = createMember(status = "WITHDRAWN", withdrawnAt = "2026-11-11T00:00:00Z")
            val tripId = createTrip()
            // 행 ID 순서와 기대 순서가 다르도록 뒤 순서의 참여자를 먼저 저장합니다.
            val laterWithdrawn = addTripMember(tripId, laterWithdrawnId, "도윤", role = "MEMBER", status = "WITHDRAWN")
            val earlierWithdrawn = addTripMember(tripId, earlierWithdrawnId, "시우", role = "MEMBER", status = "WITHDRAWN")
            val laterLeft = addTripMember(tripId, laterLeftId, "하준", role = "MEMBER", status = "LEFT", leftAt = "2026-11-10T00:00:00Z")
            val earlierLeft = addTripMember(tripId, earlierLeftId, "예준", role = "MEMBER", status = "LEFT", leftAt = "2026-11-09T00:00:00Z")
            val laterGuest = addTripMember(tripId, null, "지아", role = "MEMBER", status = "GUEST", createdAt = "2026-11-08T00:00:00Z")
            val earlierGuest = addTripMember(tripId, null, "서연", role = "MEMBER", status = "GUEST", createdAt = "2026-11-07T00:00:00Z")
            val laterJoined =
                addTripMember(tripId, laterJoinedId, "지훈", role = "MEMBER", status = "MEMBER", joinedAt = "2026-11-06T00:00:00Z")
            val earlierJoined =
                addTripMember(tripId, earlierJoinedId, "수아", role = "MEMBER", status = "MEMBER", joinedAt = "2026-11-05T00:00:00Z")
            val admin = addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")

            // when
            val result = getTripDetailUseCase.get(laterJoinedId, tripId)

            // then
            assertSoftly {
                result.participants shouldBe
                    listOf(
                        participant(admin, adminId, "민지", TripMemberRole.ADMIN, TripMemberStatus.MEMBER),
                        participant(earlierJoined, earlierJoinedId, "수아", TripMemberRole.MEMBER, TripMemberStatus.MEMBER),
                        participant(laterJoined, laterJoinedId, "지훈", TripMemberRole.MEMBER, TripMemberStatus.MEMBER),
                        participant(earlierGuest, null, "서연", TripMemberRole.MEMBER, TripMemberStatus.GUEST),
                        participant(laterGuest, null, "지아", TripMemberRole.MEMBER, TripMemberStatus.GUEST),
                        participant(earlierLeft, earlierLeftId, "예준", TripMemberRole.MEMBER, TripMemberStatus.LEFT),
                        participant(laterLeft, laterLeftId, "하준", TripMemberRole.MEMBER, TripMemberStatus.LEFT),
                        participant(earlierWithdrawn, null, "탈퇴한 사용자 1", TripMemberRole.MEMBER, TripMemberStatus.WITHDRAWN),
                        participant(laterWithdrawn, null, "탈퇴한 사용자 2", TripMemberRole.MEMBER, TripMemberStatus.WITHDRAWN),
                    )
                result.registeredMemberCount shouldBe 5
                result.myRole shouldBe TripMemberRole.MEMBER
            }
        }

        test("여행이 없거나 삭제됐으면 404, 참여하지 않았거나 나간 회원이면 403으로 거절한다") {
            // given
            val adminId = createMember()
            val leftMemberId = createMember()
            val outsiderId = createMember()
            val tripId = createTrip()
            addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            addTripMember(tripId, leftMemberId, "하준", role = "MEMBER", status = "LEFT", leftAt = "2026-11-10T00:00:00Z")
            val deletedTripId = createTrip(deletedAt = "2026-11-10T00:00:00Z")
            addTripMember(deletedTripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            val missingTripId = tripId + 1_000_000

            // when
            val failures =
                mapOf(
                    "없는 여행" to shouldThrow<BusinessException> { getTripDetailUseCase.get(adminId, missingTripId) },
                    "삭제된 여행" to shouldThrow<BusinessException> { getTripDetailUseCase.get(adminId, deletedTripId) },
                    "참여하지 않은 회원" to shouldThrow<BusinessException> { getTripDetailUseCase.get(outsiderId, tripId) },
                    "나간 회원" to shouldThrow<BusinessException> { getTripDetailUseCase.get(leftMemberId, tripId) },
                )

            // then
            failures.mapValues { it.value.errorCode } shouldBe
                mapOf(
                    "없는 여행" to CommonErrorCode.NOT_FOUND,
                    "삭제된 여행" to CommonErrorCode.NOT_FOUND,
                    "참여하지 않은 회원" to CommonErrorCode.FORBIDDEN,
                    "나간 회원" to CommonErrorCode.FORBIDDEN,
                )
        }

        test("참여자별 누적 부담액은 결제 날짜가 여행 기간 밖인 지출과 외화 지출까지 저장한 원화 부담액을 모두 더하고, 나간 회원과 탈퇴 회원의 부담액도 담는다") {
            // given
            val adminId = createMember()
            val memberId = createMember()
            val leftMemberId = createMember()
            val withdrawnMemberId = createMember(status = "WITHDRAWN", withdrawnAt = "2026-11-12T00:00:00Z")
            // 여행 기간은 2026-11-05부터 2026-11-07까지입니다.
            val tripId = createTrip()
            val admin = addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            val member = addTripMember(tripId, memberId, "지훈", role = "MEMBER", status = "MEMBER", joinedAt = "2026-11-02T00:00:00Z")
            val guest = addTripMember(tripId, null, "서연", role = "MEMBER", status = "GUEST")
            val left = addTripMember(tripId, leftMemberId, "하준", role = "MEMBER", status = "LEFT", leftAt = "2026-11-10T00:00:00Z")
            val withdrawn = addTripMember(tripId, withdrawnMemberId, "도윤", role = "MEMBER", status = "WITHDRAWN")
            // 여행 전 30,000원을 민지, 지훈과 서연이 10,000원씩 부담합니다.
            val beforeTrip = insertExpense(tripId, admin, amount = 30000, krwAmount = 30000, paidDate = "2026-11-01")
            insertShareAmount(tripId, beforeTrip, admin, amount = 10000, krwAmount = 10000)
            insertShareAmount(tripId, beforeTrip, member, amount = 10000, krwAmount = 10000)
            insertShareAmount(tripId, beforeTrip, guest, amount = 10000, krwAmount = 10000)
            // 여행 중 10.00달러(환율 1,380.55원, 13,806원)를 민지 3.34달러(4,611원), 하준 3.33달러(4,598원), 도윤 3.33달러(4,597원)로 부담합니다.
            val duringTrip =
                insertExpense(
                    tripId,
                    admin,
                    amount = 1000,
                    krwAmount = 13806,
                    currency = "USD",
                    exchangeRate = "1380.55",
                    paidDate = "2026-11-06",
                )
            insertShareAmount(tripId, duringTrip, admin, amount = 334, krwAmount = 4611)
            insertShareAmount(tripId, duringTrip, left, amount = 333, krwAmount = 4598)
            insertShareAmount(tripId, duringTrip, withdrawn, amount = 333, krwAmount = 4597)
            // 여행 뒤 9,000원을 민지 3,000원, 하준 6,000원으로 부담합니다.
            val afterTrip = insertExpense(tripId, admin, amount = 9000, krwAmount = 9000, paidDate = "2026-11-20")
            insertShareAmount(tripId, afterTrip, admin, amount = 3000, krwAmount = 3000)
            insertShareAmount(tripId, afterTrip, left, amount = 6000, krwAmount = 6000)

            // when
            val result = getTripDetailUseCase.get(memberId, tripId)

            // then
            result.participants.associate { it.tripMemberId to it.shareAmountKrw } shouldBe
                mapOf(
                    admin to BigDecimal("17611.00"),
                    member to BigDecimal("10000.00"),
                    guest to BigDecimal("10000.00"),
                    left to BigDecimal("10598.00"),
                    withdrawn to BigDecimal("4597.00"),
                )
        }

        test("삭제한 지출의 부담액은 참여자별 누적 부담액에서 빠진다") {
            // given
            val adminId = createMember()
            val memberId = createMember()
            val tripId = createTrip()
            val admin = addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            val member = addTripMember(tripId, memberId, "지훈", role = "MEMBER", status = "MEMBER", joinedAt = "2026-11-02T00:00:00Z")
            val guest = addTripMember(tripId, null, "서연", role = "MEMBER", status = "GUEST")
            // 남는 지출 12,000원은 민지 4,000원, 지훈 8,000원으로 부담합니다.
            val kept = insertExpense(tripId, admin, amount = 12000, krwAmount = 12000, paidDate = "2026-11-05")
            insertShareAmount(tripId, kept, admin, amount = 4000, krwAmount = 4000)
            insertShareAmount(tripId, kept, member, amount = 8000, krwAmount = 8000)
            // 삭제할 지출 15,000원은 민지, 지훈과 서연이 5,000원씩 부담합니다.
            val deleted = insertExpense(tripId, admin, amount = 15000, krwAmount = 15000, paidDate = "2026-11-06")
            insertShareAmount(tripId, deleted, admin, amount = 5000, krwAmount = 5000)
            insertShareAmount(tripId, deleted, member, amount = 5000, krwAmount = 5000)
            insertShareAmount(tripId, deleted, guest, amount = 5000, krwAmount = 5000)
            deleteExpenseUseCase.delete(adminId, tripId, deleted)

            // when
            val result = getTripDetailUseCase.get(memberId, tripId)

            // then
            result.participants.associate { it.tripMemberId to it.shareAmountKrw } shouldBe
                mapOf(
                    admin to BigDecimal("4000.00"),
                    member to BigDecimal("8000.00"),
                    guest to BigDecimal("0.00"),
                )
        }
    }

    private fun participant(
        tripMemberId: Long,
        memberId: Long?,
        tripNickname: String,
        role: TripMemberRole,
        status: TripMemberStatus,
    ) = TripDetailResult.Participant(
        tripMemberId = tripMemberId,
        memberId = memberId,
        tripNickname = tripNickname,
        role = role,
        participantStatus = status,
        shareAmountKrw = BigDecimal("0.00"),
    )

    private fun createMember(
        status: String = "ACTIVE",
        withdrawnAt: String? = null,
    ): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, withdrawn_at, created_at, updated_at) " +
                        "VALUES ('GOOGLE', ?::member_status, ?::timestamptz, now(), now()) RETURNING id",
                    Long::class.java,
                    status,
                    withdrawnAt,
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun createTrip(deletedAt: String? = null): Long {
        val key = UUID.randomUUID()
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, " +
                        "invite_code, idempotency_key, deleted_at, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 10, 'CONFIRMED', ?, ?, ?::timestamptz, now(), now()) " +
                        "RETURNING id",
                    Long::class.java,
                    key.toString().replace("-", "").take(20),
                    key,
                    deletedAt,
                ),
            )
        tripIds.add(id)
        return id
    }

    private fun addTripMember(
        tripId: Long,
        memberId: Long?,
        tripNickname: String,
        role: String,
        status: String,
        joinedAt: String? = null,
        leftAt: String? = null,
        createdAt: String = "2026-11-01T00:00:00Z",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, joined_at, left_at, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?::trip_member_role, ?::trip_member_status, ?::timestamptz, ?::timestamptz, ?::timestamptz, now()) " +
                    "RETURNING id",
                Long::class.java,
                tripId,
                memberId,
                tripNickname,
                role,
                status,
                joinedAt,
                leftAt,
                createdAt,
            ),
        )

    /** [tripMemberId]가 기록하고 결제한 지출을 바로 넣습니다. [amount]는 결제 통화의 최소 단위 값이고 [krwAmount]는 원화 환산액입니다. */
    private fun insertExpense(
        tripId: Long,
        tripMemberId: Long,
        amount: Long,
        krwAmount: Long,
        paidDate: String,
        currency: String = "KRW",
        exchangeRate: String = "1",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, currency, " +
                    "paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, exchange_rate_source, " +
                    "krw_amount, created_at, updated_at) " +
                    "VALUES (?, ?, '식사', 'EQUAL', ?, 0, ?, ?, ?::date, ?, ?, 'CARD', ?::numeric, 'MANUAL', ?, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                UUID.randomUUID(),
                amount,
                amount,
                currency,
                paidDate,
                tripMemberId,
                tripMemberId,
                exchangeRate,
                krwAmount,
            ),
        )

    private fun insertShareAmount(
        tripId: Long,
        expenseId: Long,
        tripMemberId: Long,
        amount: Long,
        krwAmount: Long,
    ) {
        jdbc.update(
            "INSERT INTO expense_share_amount (expense_id, trip_id, trip_member_id, amount, krw_amount, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, ?, now(), now())",
            expenseId,
            tripId,
            tripMemberId,
            amount,
            krwAmount,
        )
    }
}
