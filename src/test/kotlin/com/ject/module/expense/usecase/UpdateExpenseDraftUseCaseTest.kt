package com.ject.module.expense.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.ExpenseDraftItem
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.expense.domain.RateSource
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.expense.domain.SplitType
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class UpdateExpenseDraftUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var updateExpenseDraftUseCase: UpdateExpenseDraftUseCase

    @Autowired
    private lateinit var createExpenseDraftUseCase: CreateExpenseDraftUseCase

    @Autowired
    private lateinit var deleteExpenseDraftUseCase: DeleteExpenseDraftUseCase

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

        test(
            "지출 임시저장본을 수정하면 행을 늘리지 않고 같은 행의 입력값을 바꾸고 마지막 임시 저장 시각을 수정 시각으로 바꾸며, 처음 저장한 시각과 고유키는 그대로 둔다",
        ) {
            // given
            val trip = confirmedTrip()
            val created = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))
            jdbc.update("UPDATE expense_draft SET updated_at = '2026-11-05T03:00:00Z' WHERE id = ?", created.expenseDraftId)
            val unchangedColumns = "SELECT trip_id, created_by_trip_member_id, idempotency_key, created_at FROM expense_draft WHERE id = ?"
            val before = jdbc.queryForMap(unchangedColumns, created.expenseDraftId)
            val command =
                nameOnly("저녁 식사").copy(
                    splitType = SplitType.ITEM,
                    currency = ExpenseCurrency.USD,
                    paidDate = LocalDate.parse("2026-11-05"),
                    paymentMethod = PaymentMethod.CASH,
                    payerTripMemberId = trip.memberId,
                    amount = BigDecimal("88.00"),
                    exchangeRate = BigDecimal("1400.00"),
                    exchangeRateSource = RateSource.MANUAL,
                    tripMemberIds = listOf(trip.memberId, trip.adminId),
                    items =
                        listOf(
                            ExpenseDraftItem("파스타", BigDecimal("30.00"), null, emptyList()),
                            ExpenseDraftItem(null, BigDecimal("58.00"), null, listOf(trip.memberId)),
                        ),
                )

            // when
            val result = updateExpenseDraftUseCase.update(trip.memberMemberId, trip.tripId, created.expenseDraftId, command)

            // then
            assertSoftly {
                result.expenseDraftId shouldBe created.expenseDraftId
                result.name shouldBe "저녁 식사"
                result.splitType shouldBe SplitType.ITEM
                result.amount shouldBe BigDecimal("88.00")
                result.tripMemberIds shouldBe listOf(trip.memberId, trip.adminId)
                result.items shouldBe command.items
                result.savedAt shouldBeGreaterThan Instant.parse("2026-11-05T03:00:00Z")
                result.savedAt shouldBe findSavedAt(created.expenseDraftId)
                countDrafts(trip.tripId) shouldBe 1
                jdbc.queryForMap(unchangedColumns, created.expenseDraftId) shouldBe before
                jdbc.queryForMap(
                    "SELECT trip_member_ids::text AS trip_member_ids, items::text AS items FROM expense_draft WHERE id = ?",
                    created.expenseDraftId,
                ) shouldBe
                    mapOf(
                        "trip_member_ids" to "[${trip.memberId}, ${trip.adminId}]",
                        "items" to
                            "[{\"name\": \"파스타\", \"amount\": \"30.00\", \"original_name\": null, " +
                            "\"discount_amount\": null, \"trip_member_ids\": []}, " +
                            "{\"name\": null, \"amount\": \"58.00\", \"original_name\": null, \"discount_amount\": null, \"trip_member_ids\": [${trip.memberId}]}]",
                    )
            }
        }

        test("일부 필드를 생략해 수정하면 그 컬럼의 기존 값을 NULL이나 빈 배열로 바꾼다") {
            // given
            val trip = confirmedTrip()
            val created =
                createExpenseDraftUseCase.create(
                    trip.memberMemberId,
                    trip.tripId,
                    UUID.randomUUID(),
                    nameOnly("식사").copy(
                        splitType = SplitType.ITEM,
                        currency = ExpenseCurrency.KRW,
                        amount = BigDecimal("12000.00"),
                        tripMemberIds = listOf(trip.memberId),
                        items = listOf(ExpenseDraftItem("김밥", BigDecimal("12000.00"), null, listOf(trip.memberId))),
                    ),
                )

            // when
            val result = updateExpenseDraftUseCase.update(trip.memberMemberId, trip.tripId, created.expenseDraftId, nameOnly("식사"))

            // then
            assertSoftly {
                result.splitType shouldBe SplitType.EQUAL
                result.currency shouldBe null
                result.amount shouldBe null
                result.tripMemberIds shouldBe emptyList()
                result.items shouldBe emptyList()
                jdbc.queryForMap(
                    "SELECT split_type::text AS split_type, currency, amount, trip_member_ids::text AS trip_member_ids, " +
                        "items::text AS items FROM expense_draft WHERE id = ?",
                    created.expenseDraftId,
                ) shouldBe mapOf("split_type" to "EQUAL", "currency" to null, "amount" to null, "trip_member_ids" to "[]", "items" to "[]")
            }
        }

        test("다른 참여자의 지출 임시저장본을 수정하면 관리자여도 404로 거절하고 행을 바꾸지 않는다") {
            // given
            val trip = confirmedTrip()
            val created = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))

            // when
            val exception =
                shouldThrow<BusinessException> {
                    updateExpenseDraftUseCase.update(trip.adminMemberId, trip.tripId, created.expenseDraftId, nameOnly("저녁 식사"))
                }

            // then
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.NOT_FOUND
                jdbc.queryForObject("SELECT name FROM expense_draft WHERE id = ?", String::class.java, created.expenseDraftId) shouldBe "식사"
            }
        }

        test("이미 지운 지출 임시저장본을 수정하면 새로 만들지 않고 404로 거절한다") {
            // given
            val trip = confirmedTrip()
            val created = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))
            deleteExpenseDraftUseCase.delete(trip.memberMemberId, trip.tripId, created.expenseDraftId)

            // when
            val exception =
                shouldThrow<BusinessException> {
                    updateExpenseDraftUseCase.update(trip.memberMemberId, trip.tripId, created.expenseDraftId, nameOnly("저녁 식사"))
                }

            // then
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.NOT_FOUND
                countDrafts(trip.tripId) shouldBe 0
            }
        }

        test("여행에 참여 중이 아닌 회원이 지출 임시저장본을 수정하면 403으로 거절한다") {
            // given
            val trip = confirmedTrip()
            val created = createExpenseDraftUseCase.create(trip.memberMemberId, trip.tripId, UUID.randomUUID(), nameOnly("식사"))
            val outsiderMemberId = createMember()

            // when
            val exception =
                shouldThrow<BusinessException> {
                    updateExpenseDraftUseCase.update(outsiderMemberId, trip.tripId, created.expenseDraftId, nameOnly("저녁 식사"))
                }

            // then
            exception.errorCode shouldBe CommonErrorCode.FORBIDDEN
        }
    }

    private fun findSavedAt(expenseDraftId: Long): Instant =
        checkNotNull(jdbc.queryForObject("SELECT updated_at FROM expense_draft WHERE id = ?", Instant::class.java, expenseDraftId))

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
