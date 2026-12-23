package com.ject.module.notification.usecase

import com.ject.module.expense.domain.CreateExpenseCommand
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.expense.domain.RateSource
import com.ject.module.expense.domain.SplitType
import com.ject.module.expense.usecase.CreateExpenseUseCase
import com.ject.module.notification.domain.NotificationListResult
import com.ject.module.notification.domain.NotificationType
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** 알림 저장의 받는 회원 기준과 알림함 조회의 문구, 순서와 보관 기간을 확인합니다. 이벤트를 거치지 않고 UseCase를 직접 부릅니다. */
class NotificationUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var createNotificationsUseCase: CreateNotificationsUseCase

    @Autowired
    private lateinit var listNotificationsUseCase: ListNotificationsUseCase

    @Autowired
    private lateinit var deleteExpiredNotificationsUseCase: DeleteExpiredNotificationsUseCase

    @Autowired
    private lateinit var createExpenseUseCase: CreateExpenseUseCase

    private val tripIds = mutableListOf<Long>()
    private val memberIds = mutableListOf<Long>()

    init {
        afterEach {
            deleteNotificationsAfterAsyncEvents()
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM expense_share_amount WHERE expense_id IN (SELECT id FROM expense WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { jdbc.update("DELETE FROM member WHERE id = ?", it) }
            memberIds.clear()
        }

        context("알림 저장") {
            test("지출을 저장하면 커밋한 뒤 별도 스레드에서 결제자와 부담자에게 알림을 저장한다") {
                // given
                val trip = createTrip()

                // when
                val expenseId =
                    createExpenseUseCase
                        .create(
                            trip.admin.memberId,
                            trip.tripId,
                            UUID.randomUUID(),
                            expense(payer = trip.minji.tripMemberId, shares = listOf(trip.minji.tripMemberId, trip.jun.tripMemberId)),
                        ).expenseId
                awaitAsyncEvents()

                // then
                findNotifications(trip.tripId) shouldBe
                    listOf(
                        Row(trip.minji.memberId, "EXPENSE_CREATED", trip.admin.tripMemberId, null, expenseId),
                        Row(trip.jun.memberId, "EXPENSE_CREATED", trip.admin.tripMemberId, null, expenseId),
                    )
            }

            test("정산 요청 알림은 송금 관계의 회원 중 관리자, 나간 회원과 비로그인 참여자를 빼고 저장한다") {
                // given
                val trip = createTrip()
                val settlementId = insertSettlement(trip.tripId)

                // when
                createNotificationsUseCase.settlementRequested(
                    trip.tripId,
                    settlementId,
                    setOf(trip.admin.tripMemberId, trip.minji.tripMemberId, trip.left.tripMemberId, trip.guestId),
                )

                // then
                findNotifications(trip.tripId) shouldBe listOf(Row(trip.minji.memberId, "SETTLEMENT_REQUESTED", null, settlementId, null))
            }

            test("정산 취소 알림은 정산 요청 알림과 같은 기준으로 저장한다") {
                // given
                val trip = createTrip()
                val settlementId = insertSettlement(trip.tripId)

                // when
                createNotificationsUseCase.settlementCanceled(
                    trip.tripId,
                    settlementId,
                    setOf(trip.admin.tripMemberId, trip.minji.tripMemberId, trip.jun.tripMemberId),
                )

                // then
                findNotifications(trip.tripId) shouldBe
                    listOf(
                        Row(trip.minji.memberId, "SETTLEMENT_CANCELED", null, settlementId, null),
                        Row(trip.jun.memberId, "SETTLEMENT_CANCELED", null, settlementId, null),
                    )
            }

            test("수령 확인 알림은 참여 중인 송금인에게만 저장하고 수령인을 문구의 참여자로 둔다") {
                // given
                val trip = createTrip()
                val settlementId = insertSettlement(trip.tripId)

                // when
                createNotificationsUseCase.transferReceived(trip.tripId, settlementId, trip.minji.tripMemberId, trip.jun.tripMemberId)
                createNotificationsUseCase.transferReceived(trip.tripId, settlementId, trip.left.tripMemberId, trip.jun.tripMemberId)

                // then
                findNotifications(trip.tripId) shouldBe
                    listOf(Row(trip.minji.memberId, "TRANSFER_RECEIVED", trip.jun.tripMemberId, settlementId, null))
            }

            test("지출 등록 알림은 결제자와 부담자 중 기록자를 빼고 회원마다 하나씩 저장한다") {
                // given
                val trip = createTrip()
                val expenseId = insertExpense(trip.tripId, payerTripMemberId = trip.minji.tripMemberId, createdBy = trip.admin.tripMemberId)

                // when
                createNotificationsUseCase.expenseCreated(
                    trip.tripId,
                    expenseId,
                    createdByTripMemberId = trip.admin.tripMemberId,
                    payerTripMemberId = trip.minji.tripMemberId,
                    shareTripMemberIds = setOf(trip.admin.tripMemberId, trip.minji.tripMemberId, trip.jun.tripMemberId, trip.guestId),
                )

                // then
                findNotifications(trip.tripId) shouldBe
                    listOf(
                        Row(trip.minji.memberId, "EXPENSE_CREATED", trip.admin.tripMemberId, null, expenseId),
                        Row(trip.jun.memberId, "EXPENSE_CREATED", trip.admin.tripMemberId, null, expenseId),
                    )
            }

            test("삭제된 여행에서 받았어요를 확정해도 송금인에게 알림을 저장하지 않는다") {
                // given
                val trip = createTrip()
                val settlementId = insertSettlement(trip.tripId)
                jdbc.update("UPDATE trip SET deleted_at = now() WHERE id = ?", trip.tripId)

                // when
                createNotificationsUseCase.transferReceived(trip.tripId, settlementId, trip.minji.tripMemberId, trip.jun.tripMemberId)

                // then
                findNotifications(trip.tripId) shouldBe emptyList()
            }

            test("탈퇴한 회원에게는 여행 참여 상태와 관계없이 알림을 저장하지 않는다") {
                // given
                val trip = createTrip()
                val settlementId = insertSettlement(trip.tripId)
                jdbc.update("UPDATE member SET status = 'WITHDRAWN', withdrawn_at = now() WHERE id = ?", trip.minji.memberId)

                // when
                createNotificationsUseCase.settlementRequested(
                    trip.tripId,
                    settlementId,
                    setOf(trip.minji.tripMemberId, trip.jun.tripMemberId),
                )

                // then
                findNotifications(trip.tripId).map { it.memberId } shouldBe listOf(trip.jun.memberId)
            }
        }

        context("알림함 조회") {
            test("받은 시각의 역순으로 조회하고 문구는 조회할 때의 여행 이름과 여행방 닉네임으로 만든다") {
                // given
                val trip = createTrip()
                val settlementId = insertSettlement(trip.tripId)
                val expenseId = insertExpense(trip.tripId, payerTripMemberId = trip.minji.tripMemberId, createdBy = trip.jun.tripMemberId)
                val older =
                    insertNotification(trip.minji.memberId, "SETTLEMENT_REQUESTED", trip.tripId, null, settlementId, null, "2 hours")
                val newer =
                    insertNotification(
                        trip.minji.memberId,
                        "EXPENSE_CREATED",
                        trip.tripId,
                        trip.jun.tripMemberId,
                        null,
                        expenseId,
                        "1 hour",
                    )
                jdbc.update("UPDATE trip SET name = '오사카 여행' WHERE id = ?", trip.tripId)

                // when
                val result = listNotificationsUseCase.list(trip.minji.memberId, page = 0, size = 20)

                // then
                assertSoftly {
                    result.items.map { it.notificationId } shouldBe listOf(newer, older)
                    result.items.map { it.message } shouldBe
                        listOf("[오사카 여행] 준님이 새 지출을 등록했어요.", "[오사카 여행] 정산이 확정됐어요. 내 정산서를 확인해 주세요.")
                    result.items.map { it.isTripAvailable } shouldBe listOf(true, true)
                    result.items.map { it.type } shouldBe listOf(NotificationType.EXPENSE_CREATED, NotificationType.SETTLEMENT_REQUESTED)
                    result.totalElements shouldBe 2
                    result.hasNext shouldBe false
                }
            }

            test("문구의 참여자가 탈퇴했으면 '탈퇴한 사용자 N'으로 부른다") {
                // given
                val trip = createTrip()
                val settlementId = insertSettlement(trip.tripId)
                insertNotification(
                    trip.minji.memberId,
                    "TRANSFER_RECEIVED",
                    trip.tripId,
                    trip.jun.tripMemberId,
                    settlementId,
                    null,
                    "1 hour",
                )
                withdraw(trip.jun)

                // when
                val result = listNotificationsUseCase.list(trip.minji.memberId, page = 0, size = 20)

                // then
                result.items.map { it.message } shouldBe listOf("[도쿄 여행] 탈퇴한 사용자 1님이 받았어요를 눌렀어요.")
            }

            test("문구의 참여자가 여행을 나갔으면 먼저 나간 순서대로 '나간 회원 N'으로 부른다") {
                // given
                val trip = createTrip()
                val settlementId = insertSettlement(trip.tripId)
                val expenseId = insertExpense(trip.tripId, payerTripMemberId = trip.minji.tripMemberId, createdBy = trip.left.tripMemberId)
                insertNotification(
                    trip.minji.memberId,
                    "TRANSFER_RECEIVED",
                    trip.tripId,
                    trip.jun.tripMemberId,
                    settlementId,
                    null,
                    "2 hours",
                )
                insertNotification(trip.minji.memberId, "EXPENSE_CREATED", trip.tripId, trip.left.tripMemberId, null, expenseId, "1 hour")
                // 하준이 먼저 나가고 준이 뒤에 나갔다.
                leave(trip.left, "2026-11-09T00:00:00Z")
                leave(trip.jun, "2026-11-10T00:00:00Z")

                // when
                val result = listNotificationsUseCase.list(trip.minji.memberId, page = 0, size = 20)

                // then
                result.items.map { it.message } shouldBe
                    listOf("[도쿄 여행] 나간 회원 1님이 새 지출을 등록했어요.", "[도쿄 여행] 나간 회원 2님이 받았어요를 눌렀어요.")
            }

            test("문구의 참여자가 나간 뒤 탈퇴했으면 '탈퇴한 사용자 N'으로 부르고 뒤에 나간 회원의 번호는 바뀌지 않는다") {
                // given
                val trip = createTrip()
                val settlementId = insertSettlement(trip.tripId)
                insertNotification(
                    trip.minji.memberId,
                    "TRANSFER_RECEIVED",
                    trip.tripId,
                    trip.jun.tripMemberId,
                    settlementId,
                    null,
                    "2 hours",
                )
                insertNotification(
                    trip.minji.memberId,
                    "TRANSFER_RECEIVED",
                    trip.tripId,
                    trip.left.tripMemberId,
                    settlementId,
                    null,
                    "1 hour",
                )
                leave(trip.left, "2026-11-09T00:00:00Z")
                leave(trip.jun, "2026-11-10T00:00:00Z")
                // 탈퇴는 나간 시각을 지우지 않는다.
                withdraw(trip.left)

                // when
                val result = listNotificationsUseCase.list(trip.minji.memberId, page = 0, size = 20)

                // then
                result.items.map { it.message } shouldBe
                    listOf("[도쿄 여행] 탈퇴한 사용자 1님이 받았어요를 눌렀어요.", "[도쿄 여행] 나간 회원 2님이 받았어요를 눌렀어요.")
            }

            test("나간 여행과 삭제된 여행의 알림도 조회하되 여행을 열 수 없다고 표시한다") {
                // given
                val leftTrip = createTrip()
                val deletedTrip = createTrip()
                val leftSettlementId = insertSettlement(leftTrip.tripId)
                val deletedSettlementId = insertSettlement(deletedTrip.tripId)
                insertNotification(leftTrip.minji.memberId, "SETTLEMENT_CANCELED", leftTrip.tripId, null, leftSettlementId, null, "2 hours")
                insertNotification(
                    deletedTrip.minji.memberId,
                    "SETTLEMENT_CANCELED",
                    deletedTrip.tripId,
                    null,
                    deletedSettlementId,
                    null,
                    "1 hour",
                )
                jdbc.update("UPDATE trip_member SET status = 'LEFT' WHERE id = ?", leftTrip.minji.tripMemberId)
                jdbc.update("UPDATE trip_member SET member_id = ? WHERE id = ?", leftTrip.minji.memberId, deletedTrip.minji.tripMemberId)
                jdbc.update("UPDATE notification SET member_id = ? WHERE trip_id = ?", leftTrip.minji.memberId, deletedTrip.tripId)
                jdbc.update("UPDATE trip SET deleted_at = now() WHERE id = ?", deletedTrip.tripId)

                // when
                val result = listNotificationsUseCase.list(leftTrip.minji.memberId, page = 0, size = 20)

                // then
                result.items.map { it.tripId to it.isTripAvailable } shouldBe listOf(deletedTrip.tripId to false, leftTrip.tripId to false)
            }

            test("받은 지 30일이 지난 알림은 조회하지 않고 삭제 배치가 지운다") {
                // given
                val trip = createTrip()
                val settlementId = insertSettlement(trip.tripId)
                val recent =
                    insertNotification(trip.minji.memberId, "SETTLEMENT_REQUESTED", trip.tripId, null, settlementId, null, "29 days")
                insertNotification(trip.minji.memberId, "SETTLEMENT_CANCELED", trip.tripId, null, settlementId, null, "31 days")

                // when
                val result = listNotificationsUseCase.list(trip.minji.memberId, page = 0, size = 20)
                deleteExpiredNotificationsUseCase.delete()

                // then
                assertSoftly {
                    result.items.map { it.notificationId } shouldBe listOf(recent)
                    result.totalElements shouldBe 1
                    jdbc.queryForList("SELECT id FROM notification WHERE trip_id = ?", Long::class.java, trip.tripId) shouldBe
                        listOf(recent)
                }
            }

            test("페이지 크기만큼 나눠 조회하고 다음 페이지가 있는지 알려 준다") {
                // given
                val trip = createTrip()
                val settlementId = insertSettlement(trip.tripId)
                val ids =
                    (1..3).map {
                        insertNotification(
                            trip.minji.memberId,
                            "SETTLEMENT_REQUESTED",
                            trip.tripId,
                            null,
                            settlementId,
                            null,
                            "$it hours",
                        )
                    }

                // when
                val first = listNotificationsUseCase.list(trip.minji.memberId, page = 0, size = 2)
                val second = listNotificationsUseCase.list(trip.minji.memberId, page = 1, size = 2)

                // then
                assertSoftly {
                    first.items.map(NotificationListResult.Item::notificationId) shouldBe ids.take(2)
                    first.hasNext shouldBe true
                    second.items.map(NotificationListResult.Item::notificationId) shouldBe ids.drop(2)
                    second.hasNext shouldBe false
                }
            }
        }
    }

    private fun createTrip(): TripFixture {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 6, 'CONFIRMED', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    key.toString().replace("-", "").take(20),
                    key,
                ),
            )
        tripIds.add(tripId)
        val guestId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip_member (trip_id, trip_nickname, role, status, created_at, updated_at) " +
                        "VALUES (?, '게스트', 'MEMBER', 'GUEST', now(), now()) RETURNING id",
                    Long::class.java,
                    tripId,
                ),
            )
        return TripFixture(
            tripId = tripId,
            admin = participant(tripId, "관리자", "ADMIN", "MEMBER"),
            minji = participant(tripId, "민지", "MEMBER", "MEMBER"),
            jun = participant(tripId, "준", "MEMBER", "MEMBER"),
            left = participant(tripId, "하준", "MEMBER", "LEFT"),
            guestId = guestId,
        )
    }

    private fun participant(
        tripId: Long,
        nickname: String,
        role: String,
        status: String,
    ): Participant {
        val memberId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, created_at, updated_at) VALUES ('GOOGLE', 'ACTIVE', now(), now()) RETURNING id",
                    Long::class.java,
                ),
            )
        memberIds.add(memberId)
        val tripMemberId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                        "VALUES (?, ?, ?, ?::trip_member_role, ?::trip_member_status, now(), now()) RETURNING id",
                    Long::class.java,
                    tripId,
                    memberId,
                    nickname,
                    role,
                    status,
                ),
            )
        return Participant(memberId, tripMemberId)
    }

    private fun expense(
        payer: Long,
        shares: List<Long>,
    ): CreateExpenseCommand =
        CreateExpenseCommand(
            name = "식사",
            splitType = SplitType.EQUAL,
            currency = ExpenseCurrency.KRW,
            paidDate = LocalDate.parse("2026-11-05"),
            paymentMethod = PaymentMethod.CARD,
            payerTripMemberId = payer,
            amount = BigDecimal("12000.00"),
            discountAmount = BigDecimal("0.00"),
            exchangeRate = BigDecimal("1.00"),
            exchangeRateSource = RateSource.MANUAL,
            exchangeRateProvider = null,
            exchangeRateBaseDate = null,
            tripMemberIds = shares,
            items = null,
        )

    /** [participant]를 [leftAt]에 여행을 나간 회원으로 바꿉니다. */
    private fun leave(
        participant: Participant,
        leftAt: String,
    ) {
        jdbc.update("UPDATE trip_member SET status = 'LEFT', left_at = ?::timestamptz WHERE id = ?", leftAt, participant.tripMemberId)
    }

    private fun withdraw(participant: Participant) {
        jdbc.update("UPDATE member SET status = 'WITHDRAWN', withdrawn_at = now() WHERE id = ?", participant.memberId)
        jdbc.update("UPDATE trip_member SET status = 'WITHDRAWN', trip_nickname = NULL WHERE id = ?", participant.tripMemberId)
    }

    private fun insertSettlement(tripId: Long): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, settlement_method, status, created_at, updated_at) " +
                    "VALUES (?, 'SINGLE_CURRENCY', 'IN_PROGRESS', now(), now()) RETURNING id",
                Long::class.java,
                tripId,
            ),
        )

    private fun insertExpense(
        tripId: Long,
        payerTripMemberId: Long,
        createdBy: Long,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, currency, " +
                    "paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, exchange_rate_source, " +
                    "krw_amount, created_at, updated_at) " +
                    "VALUES (?, ?, '식사', 'EQUAL', 12000, 0, 12000, 'KRW', '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', 12000, now(), now()) " +
                    "RETURNING id",
                Long::class.java,
                tripId,
                UUID.randomUUID(),
                payerTripMemberId,
                createdBy,
            ),
        )

    /** [ago] 전에 받은 알림을 바로 넣습니다. */
    private fun insertNotification(
        memberId: Long,
        type: String,
        tripId: Long,
        actorTripMemberId: Long?,
        settlementId: Long?,
        expenseId: Long?,
        ago: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO notification (member_id, type, trip_id, actor_trip_member_id, settlement_id, expense_id, created_at) " +
                    "VALUES (?, ?::notification_type, ?, ?, ?, ?, now() - ?::interval) RETURNING id",
                Long::class.java,
                memberId,
                type,
                tripId,
                actorTripMemberId,
                settlementId,
                expenseId,
                ago,
            ),
        )

    private fun findNotifications(tripId: Long): List<Row> =
        jdbc.query(
            "SELECT member_id, type::text AS type, actor_trip_member_id, settlement_id, expense_id FROM notification " +
                "WHERE trip_id = ? ORDER BY member_id",
            { rs, _ ->
                Row(
                    rs.getLong("member_id"),
                    rs.getString("type"),
                    rs.getObject("actor_trip_member_id") as Long?,
                    rs.getObject("settlement_id") as Long?,
                    rs.getObject("expense_id") as Long?,
                )
            },
            tripId,
        )

    private data class Participant(
        val memberId: Long,
        val tripMemberId: Long,
    )

    private data class TripFixture(
        val tripId: Long,
        val admin: Participant,
        val minji: Participant,
        val jun: Participant,
        val left: Participant,
        val guestId: Long,
    )

    private data class Row(
        val memberId: Long,
        val type: String,
        val actorTripMemberId: Long?,
        val settlementId: Long?,
        val expenseId: Long?,
    )
}
