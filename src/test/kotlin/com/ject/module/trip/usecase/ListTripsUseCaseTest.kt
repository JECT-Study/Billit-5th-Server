package com.ject.module.trip.usecase

import com.ject.module.expense.usecase.DeleteExpenseUseCase
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripScheduleStatus
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

class ListTripsUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var listTripsUseCase: ListTripsUseCase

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

        test("확정 후 여행은 오늘이 시작일 전이면 UPCOMING, 시작일부터 종료일까지 ONGOING, 종료일 뒤면 ENDED이고 필터도 같은 기준으로 나눈다") {
            // given
            val memberId = createMember()
            val tripId = createTrip(status = "CONFIRMED", startDate = "2026-11-10", endDate = "2026-11-12")
            addTripMember(tripId, memberId, "민지", role = "ADMIN", status = "MEMBER")
            val expected =
                mapOf(
                    "2026-11-09" to TripScheduleStatus.UPCOMING,
                    "2026-11-10" to TripScheduleStatus.ONGOING,
                    "2026-11-12" to TripScheduleStatus.ONGOING,
                    "2026-11-13" to TripScheduleStatus.ENDED,
                )

            // when
            val scheduleStatuses = expected.mapValues { list(memberId, LocalDate.parse(it.key)).items.single().scheduleStatus }
            val matchedFilters =
                expected.mapValues { (today, _) ->
                    TripScheduleStatus.entries.filter { list(memberId, LocalDate.parse(today), it).items.isNotEmpty() }
                }

            // then
            assertSoftly {
                scheduleStatuses shouldBe expected
                matchedFilters shouldBe expected.mapValues { listOf(it.value) }
            }
        }

        test("확정 전 여행은 시작일과 종료일이 지났어도 INVITING이고 INVITING 필터에만 들어간다") {
            // given
            val memberId = createMember()
            val tripId = createTrip(status = "UNCONFIRMED", startDate = "2026-11-01", endDate = "2026-11-02")
            addTripMember(tripId, memberId, "민지", role = "ADMIN", status = "MEMBER")
            val today = LocalDate.parse("2026-11-20")

            // when
            val all = list(memberId, today)
            val matchedFilters = TripScheduleStatus.entries.filter { list(memberId, today, it).items.isNotEmpty() }

            // then
            assertSoftly {
                all.items.single().scheduleStatus shouldBe TripScheduleStatus.INVITING
                matchedFilters shouldBe listOf(TripScheduleStatus.INVITING)
            }
        }

        test("나간 여행, 삭제된 여행과 참여하지 않은 여행은 빼고, 등록 인원에는 나간 회원과 탈퇴 회원을 세지 않는다") {
            // given
            val memberId = createMember()
            val otherMemberId = createMember()
            val leftMemberId = createMember()
            val withdrawnMemberId = createMember(status = "WITHDRAWN", withdrawnAt = "2026-11-03T00:00:00Z")
            val joinedTripId = createTrip()
            addTripMember(joinedTripId, otherMemberId, "민지", role = "ADMIN", status = "MEMBER")
            addTripMember(joinedTripId, memberId, "지훈", role = "MEMBER", status = "MEMBER")
            addTripMember(joinedTripId, null, "서연", role = "MEMBER", status = "GUEST")
            addTripMember(joinedTripId, leftMemberId, "하준", role = "MEMBER", status = "LEFT")
            addTripMember(joinedTripId, withdrawnMemberId, "도윤", role = "MEMBER", status = "WITHDRAWN")
            val leftTripId = createTrip()
            addTripMember(leftTripId, otherMemberId, "민지", role = "ADMIN", status = "MEMBER")
            addTripMember(leftTripId, memberId, "지훈", role = "MEMBER", status = "LEFT")
            val deletedTripId = createTrip(deletedAt = "2026-11-05T00:00:00Z")
            addTripMember(deletedTripId, memberId, "지훈", role = "ADMIN", status = "MEMBER")
            val otherTripId = createTrip()
            addTripMember(otherTripId, otherMemberId, "민지", role = "ADMIN", status = "MEMBER")

            // when
            val result = list(memberId, LocalDate.parse("2026-11-20"))

            // then
            val trip = result.items.single()
            assertSoftly {
                result.totalElements shouldBe 1
                trip.tripId shouldBe joinedTripId
                trip.registeredMemberCount shouldBe 3
                trip.myRole shouldBe TripMemberRole.MEMBER
                trip.myShareAmountKrw shouldBe BigDecimal("0.00")
            }
        }

        test("만든 시각의 역순, 같으면 여행 ID의 역순으로 정렬하고 필터를 적용한 결과에 페이지를 나눈다") {
            // given
            val memberId = createMember()
            val olderTripId = createTrip(createdAt = "2026-11-01T00:00:00Z")
            val sameTimeTripIds = List(3) { createTrip(createdAt = "2026-11-02T00:00:00Z") }
            val filteredOutTripId = createTrip(status = "CONFIRMED", createdAt = "2026-11-03T00:00:00Z")
            (listOf(olderTripId, filteredOutTripId) + sameTimeTripIds).forEach {
                addTripMember(it, memberId, "민지", role = "ADMIN", status = "MEMBER")
            }
            val today = LocalDate.parse("2026-11-20")

            // when
            val firstPage = list(memberId, today, TripScheduleStatus.INVITING, page = 0, size = 3)
            val secondPage = list(memberId, today, TripScheduleStatus.INVITING, page = 1, size = 3)
            val beyondLastPage = list(memberId, today, TripScheduleStatus.INVITING, page = 2, size = 3)
            val unfiltered = list(memberId, today)

            // then
            assertSoftly {
                firstPage.items.map { it.tripId } shouldBe sameTimeTripIds.reversed()
                firstPage.totalElements shouldBe 4
                firstPage.hasNext shouldBe true
                secondPage.items.map { it.tripId } shouldBe listOf(olderTripId)
                secondPage.hasNext shouldBe false
                beyondLastPage.items shouldBe emptyList()
                beyondLastPage.totalElements shouldBe 4
                beyondLastPage.hasNext shouldBe false
                unfiltered.items.map { it.tripId } shouldBe listOf(filteredOutTripId) + sameTimeTripIds.reversed() + olderTripId
            }
        }

        test("시작일이 오늘과 가까운 순으로 정렬하고 차이가 같으면 최근에 만든 여행을 먼저 두며 페이지 경계에서도 순서가 이어진다") {
            // given
            val memberId = createMember()
            val today = LocalDate.parse("2026-11-20")
            val farPast = createTrip(startDate = "2026-11-01", endDate = "2026-12-31", createdAt = "2026-11-01T00:00:00Z") // 19일
            val past2 = createTrip(startDate = "2026-11-18", endDate = "2026-12-31", createdAt = "2026-11-01T00:00:00Z") // 2일
            val future2Newer = createTrip(startDate = "2026-11-22", endDate = "2026-12-31", createdAt = "2026-11-02T00:00:00Z") // 2일, 더 최근
            val todayTrip = createTrip(startDate = "2026-11-20", endDate = "2026-12-31", createdAt = "2026-11-01T00:00:00Z") // 0일
            val future5 = createTrip(startDate = "2026-11-25", endDate = "2026-12-31", createdAt = "2026-11-01T00:00:00Z") // 5일
            val all = listOf(farPast, past2, future2Newer, todayTrip, future5)
            all.forEach { addTripMember(it, memberId, "민지", role = "ADMIN", status = "MEMBER") }

            // when
            val pages = (0..2).map { list(memberId, today, page = it, size = 2).items.map { item -> item.tripId } }

            // then
            pages shouldBe listOf(listOf(todayTrip, future2Newer), listOf(past2, future5), listOf(farPast))
        }

        test("여행 카드의 내 누적액은 여행 전체 지출 합계가 아니라 그 여행에서 내가 부담한 원화 부담액의 합계이고, 지출이 없는 여행은 0원이다") {
            // given
            val memberId = createMember()
            val otherMemberId = createMember()
            val tokyoTripId = createTrip(status = "CONFIRMED")
            val myTokyoId = addTripMember(tokyoTripId, memberId, "민지", role = "ADMIN", status = "MEMBER")
            val otherTokyoId = addTripMember(tokyoTripId, otherMemberId, "지훈", role = "MEMBER", status = "MEMBER")
            // 12,000원을 내가 4,000원, 지훈이 8,000원 부담합니다.
            val meal = insertExpense(tokyoTripId, myTokyoId, amount = 12000, krwAmount = 12000)
            insertShareAmount(tokyoTripId, meal, myTokyoId, amount = 4000, krwAmount = 4000)
            insertShareAmount(tokyoTripId, meal, otherTokyoId, amount = 8000, krwAmount = 8000)
            // 10.00달러(환율 1,380.55원, 13,806원)를 내가 3.34달러(4,611원), 지훈이 6.66달러(9,195원) 부담합니다.
            val taxi =
                insertExpense(tokyoTripId, otherTokyoId, amount = 1000, krwAmount = 13806, currency = "USD", exchangeRate = "1380.55")
            insertShareAmount(tokyoTripId, taxi, myTokyoId, amount = 334, krwAmount = 4611)
            insertShareAmount(tokyoTripId, taxi, otherTokyoId, amount = 666, krwAmount = 9195)
            val osakaTripId = createTrip(status = "CONFIRMED")
            val otherOsakaId = addTripMember(osakaTripId, otherMemberId, "지훈", role = "ADMIN", status = "MEMBER")
            val myOsakaId = addTripMember(osakaTripId, memberId, "민지", role = "MEMBER", status = "MEMBER")
            // 다른 여행의 10,000원을 내가 7,000원, 지훈이 3,000원 부담합니다.
            val lodging = insertExpense(osakaTripId, otherOsakaId, amount = 10000, krwAmount = 10000)
            insertShareAmount(osakaTripId, lodging, myOsakaId, amount = 7000, krwAmount = 7000)
            insertShareAmount(osakaTripId, lodging, otherOsakaId, amount = 3000, krwAmount = 3000)
            val tripWithoutExpenseId = createTrip(status = "CONFIRMED")
            addTripMember(tripWithoutExpenseId, memberId, "민지", role = "ADMIN", status = "MEMBER")

            // when
            val result = list(memberId, LocalDate.parse("2026-11-20"))

            // then
            result.items.associate { it.tripId to it.myShareAmountKrw } shouldBe
                mapOf(
                    tokyoTripId to BigDecimal("8611.00"),
                    osakaTripId to BigDecimal("7000.00"),
                    tripWithoutExpenseId to BigDecimal("0.00"),
                )
        }

        test("삭제한 지출의 부담액은 여행 카드의 내 누적액에서 빠진다") {
            // given
            val memberId = createMember()
            val tripId = createTrip(status = "CONFIRMED")
            val tripMemberId = addTripMember(tripId, memberId, "민지", role = "ADMIN", status = "MEMBER")
            val kept = insertExpense(tripId, tripMemberId, amount = 4000, krwAmount = 4000)
            insertShareAmount(tripId, kept, tripMemberId, amount = 4000, krwAmount = 4000)
            val deleted = insertExpense(tripId, tripMemberId, amount = 6000, krwAmount = 6000)
            insertShareAmount(tripId, deleted, tripMemberId, amount = 6000, krwAmount = 6000)
            deleteExpenseUseCase.delete(memberId, tripId, deleted)

            // when
            val result = list(memberId, LocalDate.parse("2026-11-20"))

            // then
            result.items.single().myShareAmountKrw shouldBe BigDecimal("4000.00")
        }
    }

    private fun list(
        memberId: Long,
        today: LocalDate,
        filter: TripScheduleStatus? = null,
        page: Int = 0,
        size: Int = 20,
    ) = listTripsUseCase.list(memberId, filter, today, page, size)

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

    private fun createTrip(
        status: String = "UNCONFIRMED",
        startDate: String = "2026-11-05",
        endDate: String = "2026-11-07",
        createdAt: String = "2026-11-01T00:00:00Z",
        deletedAt: String? = null,
    ): Long {
        val key = UUID.randomUUID()
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, " +
                        "invite_code, idempotency_key, deleted_at, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', ?::date, ?::date, 'JP', 'JPY', 10, ?::trip_status, ?, ?, " +
                        "?::timestamptz, ?::timestamptz, now()) RETURNING id",
                    Long::class.java,
                    startDate,
                    endDate,
                    status,
                    key.toString().replace("-", "").take(20),
                    key,
                    deletedAt,
                    createdAt,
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
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?::trip_member_role, ?::trip_member_status, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                memberId,
                tripNickname,
                role,
                status,
            ),
        )

    /** [tripMemberId]가 기록하고 결제한 지출을 바로 넣습니다. [amount]는 결제 통화의 최소 단위 값이고 [krwAmount]는 원화 환산액입니다. */
    private fun insertExpense(
        tripId: Long,
        tripMemberId: Long,
        amount: Long,
        krwAmount: Long,
        currency: String = "KRW",
        exchangeRate: String = "1",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, currency, " +
                    "paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, exchange_rate_source, " +
                    "krw_amount, created_at, updated_at) " +
                    "VALUES (?, ?, '식사', 'EQUAL', ?, 0, ?, ?, '2026-11-05', ?, ?, 'CARD', ?::numeric, 'MANUAL', ?, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                UUID.randomUUID(),
                amount,
                amount,
                currency,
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
