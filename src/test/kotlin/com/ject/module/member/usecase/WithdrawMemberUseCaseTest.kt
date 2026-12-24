package com.ject.module.member.usecase

import com.ject.external.storage.ObjectStorage
import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.auth.domain.AppleRefreshTokenRepository
import com.ject.module.auth.domain.AuthErrorCode
import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.module.auth.usecase.port.AppleAuthorizationPort
import com.ject.module.auth.usecase.port.KakaoUnlinkPort
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.expense.domain.SplitType
import com.ject.module.expense.usecase.CreateExpenseDraftUseCase
import com.ject.module.member.domain.WithdrawalReasonType
import com.ject.module.notification.implement.ParticipantNameResolver
import com.ject.module.notification.usecase.RegisterPushTokenUseCase
import com.ject.module.settlement.domain.SettlementBalance
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.SettlementTotal
import com.ject.module.settlement.usecase.GetSettlementDetailUseCase
import com.ject.module.settlement.usecase.GetSettlementStatementUseCase
import com.ject.module.settlement.usecase.ListMySettlementsUseCase
import com.ject.module.trip.domain.TripRepository
import com.ject.module.trip.usecase.GetTripDetailUseCase
import com.ject.support.IntegrationTestSupport
import com.nimbusds.jwt.SignedJWT
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.mockito.ArgumentMatchers.anyCollection
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.QueryTimeoutException
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WithdrawMemberUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var settlementRepository: SettlementRepository

    @Autowired
    private lateinit var withdrawMemberUseCase: WithdrawMemberUseCase

    @Autowired
    private lateinit var authTokenCreator: AuthTokenCreator

    @Autowired
    private lateinit var registerPushTokenUseCase: RegisterPushTokenUseCase

    @Autowired
    private lateinit var getSettlementDetailUseCase: GetSettlementDetailUseCase

    @Autowired
    private lateinit var participantNameResolver: ParticipantNameResolver

    @Autowired
    private lateinit var getSettlementStatementUseCase: GetSettlementStatementUseCase

    @Autowired
    private lateinit var appleRefreshTokenRepository: AppleRefreshTokenRepository

    @Autowired
    private lateinit var objectStorage: ObjectStorage

    @Autowired
    private lateinit var getTripDetailUseCase: GetTripDetailUseCase

    @Autowired
    private lateinit var createExpenseDraftUseCase: CreateExpenseDraftUseCase

    @Autowired
    private lateinit var listMySettlementsUseCase: ListMySettlementsUseCase

    @MockitoBean
    private lateinit var appleAuthorizationPort: AppleAuthorizationPort

    @MockitoBean
    private lateinit var kakaoUnlinkPort: KakaoUnlinkPort

    @MockitoSpyBean
    private lateinit var tripRepository: TripRepository

    @MockitoSpyBean
    private lateinit var expenseDraftRepository: ExpenseDraftRepository

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()
    private val imageKeys = mutableListOf<String>()
    private var existingWithdrawalReasonIds = emptySet<String>()

    init {
        beforeEach {
            existingWithdrawalReasonIds =
                jdbc.queryForList("SELECT id::text FROM withdrawal_reason", String::class.java).filterNotNull().toSet()
        }

        afterEach {
            deleteNotificationsAfterAsyncEvents()
            newWithdrawalReasons().forEach { jdbc.update("DELETE FROM withdrawal_reason WHERE id = ?::uuid", it["id"]) }
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM transfer WHERE trip_id = ?", id)
                jdbc.update(
                    "DELETE FROM settlement_expense_share WHERE settlement_expense_id IN (SELECT id FROM settlement_expense WHERE trip_id = ?)",
                    id,
                )
                jdbc.update("DELETE FROM settlement_expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM settlement_total WHERE settlement_id IN (SELECT id FROM settlement WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM settlement_balance WHERE settlement_id IN (SELECT id FROM settlement WHERE trip_id = ?)", id)
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM manual_exchange_rate WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense_draft WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM apple_refresh_token WHERE member_id = ?", id)
                jdbc.update("DELETE FROM login_history WHERE member_id = ?", id)
                jdbc.update("DELETE FROM push_device WHERE member_id = ?", id)
                jdbc.update("DELETE FROM notification_setting WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
            imageKeys.forEach { objectStorage.delete(it) }
            imageKeys.clear()
        }

        test("탈퇴하면 회원은 탈퇴 상태가 되고 소셜 식별값, 닉네임, 선택 동의 시각, 로그인 세션, 모든 기기의 푸시 토큰, 알림 설정과 프로필 이미지를 지운다") {
            // given
            val memberId = createMember("GOOGLE")
            val imageKey = putProfileImage(memberId)
            registerPushToken(memberId, authTokenCreator.createMemberTokens(memberId).accessToken, "ExponentPushToken[withdraw-phone]")
            registerPushToken(memberId, authTokenCreator.createMemberTokens(memberId).accessToken, "ExponentPushToken[withdraw-tablet]")
            jdbc.update(
                "INSERT INTO notification_setting " +
                    "(member_id, is_settlement_push_enabled, is_received_push_enabled, is_expense_push_enabled, updated_at) " +
                    "VALUES (?, FALSE, TRUE, TRUE, now())",
                memberId,
            )

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            val member =
                jdbc.queryForMap(
                    "SELECT status::text AS status, social_provider_user_id, nickname, marketing_push_agreed_at, " +
                        "marketing_night_push_agreed_at, ocr_agreed_at, profile_image_key, withdrawn_at, updated_at FROM member WHERE id = ?",
                    memberId,
                )
            assertSoftly {
                member["status"] shouldBe "WITHDRAWN"
                member["withdrawn_at"] shouldNotBe null
                member["updated_at"] shouldBe member["withdrawn_at"]
                listOf(
                    "social_provider_user_id",
                    "nickname",
                    "marketing_push_agreed_at",
                    "marketing_night_push_agreed_at",
                    "ocr_agreed_at",
                    "profile_image_key",
                ).associateWith { member[it] } shouldBe
                    mapOf(
                        "social_provider_user_id" to null,
                        "nickname" to null,
                        "marketing_push_agreed_at" to null,
                        "marketing_night_push_agreed_at" to null,
                        "ocr_agreed_at" to null,
                        "profile_image_key" to null,
                    )
                count("SELECT count(*) FROM auth_session WHERE member_id = ?", memberId) shouldBe 0
                count("SELECT count(*) FROM push_device WHERE member_id = ?", memberId) shouldBe 0
                count("SELECT count(*) FROM notification_setting WHERE member_id = ?", memberId) shouldBe 0
                objectExists(imageKey) shouldBe false
            }
        }

        test("탈퇴하면 참여 중이거나 나간 여행의 참여 정보를 탈퇴로 바꾸고 여행방 닉네임을 비우며 본인 개인 환율과 본인이 받은 알림만 지운다") {
            // given
            val memberId = createMember("GOOGLE")
            val otherMemberId = createMember("GOOGLE")
            val tripId = createTrip()
            val myTripMemberId = addTripMember(tripId, memberId, "민지", "ADMIN", "MEMBER")
            val otherTripMemberId = addTripMember(tripId, otherMemberId, "지훈", "MEMBER", "MEMBER")
            val leftTripId = createTrip()
            val leftTripMemberId = addTripMember(leftTripId, memberId, "민지", "MEMBER", "LEFT")
            addManualRate(tripId, myTripMemberId)
            addManualRate(leftTripId, leftTripMemberId)
            addManualRate(tripId, otherTripMemberId)
            val settlementId = createSettlement(tripId, "CANCELED", myTripMemberId)
            listOf(memberId, otherMemberId).forEach {
                jdbc.update(
                    "INSERT INTO notification (member_id, type, trip_id, settlement_id, created_at) VALUES (?, 'SETTLEMENT_CANCELED', ?, ?, now())",
                    it,
                    tripId,
                    settlementId,
                )
            }

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            val tripMembers =
                jdbc.queryForList(
                    "SELECT id, member_id, status::text AS status, trip_nickname FROM trip_member WHERE trip_id IN (?, ?)",
                    tripId,
                    leftTripId,
                )
            assertSoftly {
                tripMembers shouldContainExactlyInAnyOrder
                    listOf(
                        mapOf("id" to myTripMemberId, "member_id" to memberId, "status" to "WITHDRAWN", "trip_nickname" to null),
                        mapOf("id" to leftTripMemberId, "member_id" to memberId, "status" to "WITHDRAWN", "trip_nickname" to null),
                        mapOf("id" to otherTripMemberId, "member_id" to otherMemberId, "status" to "MEMBER", "trip_nickname" to "지훈"),
                    )
                jdbc.queryForList(
                    "SELECT created_by_trip_member_id FROM manual_exchange_rate WHERE trip_id IN (?, ?)",
                    Long::class.java,
                    tripId,
                    leftTripId,
                ) shouldBe listOf(otherTripMemberId)
                jdbc.queryForList("SELECT member_id FROM notification WHERE trip_id = ?", Long::class.java, tripId) shouldBe
                    listOf(otherMemberId)
            }
        }

        test("탈퇴하면 완료·취소 정산에서 회원의 송금 관계와 부담액을 지우고 삭제 시각을 기록하며 결제한 포함 지출과 정산중 정산은 그대로 둔다") {
            // given
            val memberId = createMember("GOOGLE")
            val tripId = createTrip()
            val me = addTripMember(tripId, memberId, "민지", "MEMBER", "MEMBER")
            val otherMemberId = createMember("GOOGLE")
            val other = addTripMember(tripId, otherMemberId, "지훈", "ADMIN", "MEMBER")
            val third = addTripMember(tripId, createMember("GOOGLE"), "서연", "MEMBER", "MEMBER")

            val completed = createSettlement(tripId, "COMPLETED", other)
            val myExpense = includeExpense(tripId, completed, payer = me, shares = listOf(me, other))
            val otherExpense = includeExpense(tripId, completed, payer = other, shares = listOf(me, other, third))
            saveResult(
                completed,
                "KRW",
                total = 500,
                expenseCount = 2,
                paid = mapOf(me to 200L, other to 300L),
                shared = mapOf(me to 200L, other to 200L, third to 100L),
            )
            insertTransfer(tripId, completed, sender = other, receiver = me)
            val keptTransfer = insertTransfer(tripId, completed, sender = third, receiver = other)

            val canceled = createSettlement(tripId, "CANCELED", other)
            val canceledExpense = includeExpense(tripId, canceled, payer = other, shares = listOf(other, third))
            saveResult(
                canceled,
                "KRW",
                total = 200,
                expenseCount = 1,
                paid = mapOf(other to 200L),
                shared = mapOf(other to 100L, third to 100L),
            )
            insertTransfer(tripId, canceled, sender = me, receiver = other)

            val inProgress = createSettlement(tripId, "IN_PROGRESS", other)
            val inProgressExpense = includeExpense(tripId, inProgress, payer = me, shares = listOf(me, other))
            saveResult(
                inProgress,
                "KRW",
                total = 200,
                expenseCount = 1,
                paid = mapOf(me to 200L),
                shared = mapOf(me to 100L, other to 100L),
            )
            val inProgressTransfer = insertTransfer(tripId, inProgress, sender = other, receiver = me)

            val unrelated = createSettlement(tripId, "COMPLETED", other)
            val unrelatedExpense = includeExpense(tripId, unrelated, payer = other, shares = listOf(other, third))
            saveResult(
                unrelated,
                "KRW",
                total = 200,
                expenseCount = 1,
                paid = mapOf(other to 200L),
                shared = mapOf(other to 100L, third to 100L),
            )
            val unrelatedTransfer = insertTransfer(tripId, unrelated, sender = third, receiver = other)

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            val withdrawnAt =
                jdbc
                    .queryForObject(
                        "SELECT withdrawn_at FROM member WHERE id = ?",
                        Timestamp::class.java,
                        memberId,
                    )?.toInstant()
            assertSoftly {
                findShares(tripId) shouldContainExactlyInAnyOrder
                    listOf(
                        myExpense to other,
                        otherExpense to other,
                        otherExpense to third,
                        canceledExpense to other,
                        canceledExpense to third,
                        inProgressExpense to me,
                        inProgressExpense to other,
                        unrelatedExpense to other,
                        unrelatedExpense to third,
                    )
                findSnapshotExpenseIds(tripId) shouldContain myExpense
                findTransferIds(tripId) shouldContainExactlyInAnyOrder listOf(keptTransfer, inProgressTransfer, unrelatedTransfer)
                findRecordsDeletedAt(completed) shouldBe withdrawnAt
                findRecordsDeletedAt(canceled) shouldBe withdrawnAt
                findRecordsDeletedAt(inProgress) shouldBe null
                findRecordsDeletedAt(unrelated) shouldBe null
                findBalanceMemberIds(completed) shouldContainExactlyInAnyOrder listOf(other, third)
                findBalanceMemberIds(inProgress) shouldContainExactlyInAnyOrder listOf(me, other)
            }
        }

        test("완료된 정산의 유일한 결제자가 탈퇴해도 남은 참여자의 정산 목록, 상세와 정산서는 탈퇴 전과 같은 금액을 반환한다") {
            // given
            val payerMemberId = createMember("GOOGLE")
            val tripId = createTrip()
            val payer = addTripMember(tripId, payerMemberId, "민지", "MEMBER", "MEMBER")
            val otherMemberId = createMember("GOOGLE")
            val other = addTripMember(tripId, otherMemberId, "지훈", "ADMIN", "MEMBER")
            val completed = createSettlement(tripId, "COMPLETED", other)
            val expense = includeExpense(tripId, completed, payer = payer, shares = listOf(payer, other))
            saveResult(
                completed,
                "KRW",
                total = 200,
                expenseCount = 1,
                paid = mapOf(payer to 200L),
                shared = mapOf(payer to 100L, other to 100L),
            )
            insertTransfer(tripId, completed, sender = other, receiver = payer)
            val listBefore = listMySettlementsUseCase.list(otherMemberId, null, 0, 20)
            val detailBefore = getSettlementDetailUseCase.get(otherMemberId, tripId, completed)
            val statementBefore = getSettlementStatementUseCase.get(otherMemberId, tripId, completed, other)

            // when
            withdrawMemberUseCase.withdraw(payerMemberId, emptySet(), null)

            // then
            val detail = getSettlementDetailUseCase.get(otherMemberId, tripId, completed)
            val statement = getSettlementStatementUseCase.get(otherMemberId, tripId, completed, other)
            assertSoftly {
                listMySettlementsUseCase.list(otherMemberId, null, 0, 20) shouldBe listBefore
                listBefore.items
                    .single()
                    .summary.mySendTotals
                    .single()
                    .amount
                    .toLong() shouldBe 100L
                detail.totals shouldBe detailBefore.totals
                detail.expenseCount shouldBe 1
                detail.tripMemberIds shouldBe listOf(other)
                statement.totals shouldBe statementBefore.totals
                statement.balances shouldBe statementBefore.balances
                statement.transfers shouldBe emptyList()
                statement.expenses.map { it.expenseId } shouldBe listOf(expense)
                statement.participants.map { it.tripNickname } shouldContain "탈퇴한 사용자 1"
            }
        }

        test("탈퇴하면 정산중 정산에서 상대방도 이미 탈퇴한 송금 관계만 지우고 그 정산에 기록 삭제 시각을 남기며 상대방이 참여 중인 송금 관계와 정산 상태는 그대로 둔다") {
            // given
            val memberId = createMember("GOOGLE")
            val tripId = createTrip()
            val me = addTripMember(tripId, memberId, "민지", "MEMBER", "MEMBER")
            val earlier = addTripMember(tripId, createMember("GOOGLE"), "지훈", "MEMBER", "WITHDRAWN")
            val active = addTripMember(tripId, createMember("GOOGLE"), "서연", "ADMIN", "MEMBER")

            val inProgress = createSettlement(tripId, "IN_PROGRESS", active)
            insertTransfer(tripId, inProgress, sender = earlier, receiver = me)
            insertTransfer(tripId, inProgress, sender = me, receiver = earlier)
            val keptToActive = insertTransfer(tripId, inProgress, sender = me, receiver = active)
            val keptFromActive = insertTransfer(tripId, inProgress, sender = active, receiver = me)
            val keptUnrelated = insertTransfer(tripId, inProgress, sender = earlier, receiver = active)

            val completed = createSettlement(tripId, "COMPLETED", active)
            insertTransfer(tripId, completed, sender = earlier, receiver = me)
            val keptCompleted = insertTransfer(tripId, completed, sender = active, receiver = earlier)

            val untouched = createSettlement(tripId, "IN_PROGRESS", active)
            val keptUntouched = insertTransfer(tripId, untouched, sender = me, receiver = active)

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            assertSoftly {
                findTransferIds(tripId) shouldContainExactlyInAnyOrder
                    listOf(keptToActive, keptFromActive, keptUnrelated, keptCompleted, keptUntouched)
                jdbc.queryForObject("SELECT status::text FROM settlement WHERE id = ?", String::class.java, inProgress) shouldBe
                    "IN_PROGRESS"
                findRecordsDeletedAt(inProgress) shouldNotBe null
                findRecordsDeletedAt(untouched) shouldBe null
                jdbc.queryForObject("SELECT status::text FROM settlement WHERE id = ?", String::class.java, completed) shouldBe "COMPLETED"
            }
        }

        test("관리자가 탈퇴하면 정산중 정산에서 함께 탈퇴한 비로그인 참여자 사이와 관리자와의 송금 관계도 지우고 참여 중인 회원과의 송금 관계는 그대로 둔다") {
            // given
            val adminMemberId = createMember("GOOGLE")
            val tripId = createTrip()
            val admin = addTripMember(tripId, adminMemberId, "민지", "ADMIN", "MEMBER")
            val active = addTripMember(tripId, createMember("GOOGLE"), "지훈", "MEMBER", "MEMBER")
            val guest = addGuest(tripId, "서연")
            val otherGuest = addGuest(tripId, "도윤")

            val inProgress = createSettlement(tripId, "IN_PROGRESS", admin)
            insertTransfer(tripId, inProgress, sender = guest, receiver = otherGuest)
            insertTransfer(tripId, inProgress, sender = guest, receiver = admin)
            val keptToActive = insertTransfer(tripId, inProgress, sender = otherGuest, receiver = active)

            // when
            withdrawMemberUseCase.withdraw(adminMemberId, emptySet(), null)

            // then
            assertSoftly {
                findTransferIds(tripId) shouldContainExactlyInAnyOrder listOf(keptToActive)
                jdbc.queryForObject("SELECT status::text FROM settlement WHERE id = ?", String::class.java, inProgress) shouldBe
                    "IN_PROGRESS"
            }
        }

        test("탈퇴 회원의 기록을 이미 지운 정산이면 처음 기록한 삭제 시각을 바꾸지 않는다") {
            // given
            val memberId = createMember("GOOGLE")
            val tripId = createTrip()
            val me = addTripMember(tripId, memberId, "민지", "MEMBER", "MEMBER")
            val other = addTripMember(tripId, createMember("GOOGLE"), "지훈", "ADMIN", "MEMBER")
            val completed = createSettlement(tripId, "COMPLETED", other)
            insertTransfer(tripId, completed, sender = me, receiver = other)
            val firstDeletedAt = Instant.parse("2026-12-01T00:00:00Z")
            jdbc.update("UPDATE settlement SET records_deleted_at = ? WHERE id = ?", Timestamp.from(firstDeletedAt), completed)

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            assertSoftly {
                findTransferIds(tripId) shouldBe emptyList()
                findRecordsDeletedAt(completed) shouldBe firstDeletedAt
            }
        }

        test("관리자가 탈퇴하면 그 여행을 삭제해 다른 참여자의 조회를 404로 거절하고, 준비 정산은 지출 점유를 풀어 논리 삭제하며 발행 정산은 다른 참여자의 내 정산 목록에 남긴다") {
            // given
            val memberId = createMember("GOOGLE")
            val otherMemberId = createMember("GOOGLE")
            val tripId = createTrip()
            val me = addTripMember(tripId, memberId, "민지", "ADMIN", "MEMBER")
            val other = addTripMember(tripId, otherMemberId, "지훈", "MEMBER", "MEMBER")
            val draft = createSettlement(tripId, "DRAFT", me)
            val draftExpense = occupyExpense(tripId, draft, payer = other)
            val inProgress = createSettlement(tripId, "IN_PROGRESS", me)
            val inProgressExpense = includeExpense(tripId, inProgress, payer = other, shares = listOf(me, other))
            saveResult(
                inProgress,
                "KRW",
                total = 200,
                expenseCount = 1,
                paid = mapOf(other to 200L),
                shared = mapOf(other to 100L, me to 100L),
            )
            val joinedTripId = createTrip()
            val joinedTripAdmin = addTripMember(joinedTripId, otherMemberId, "지훈", "ADMIN", "MEMBER")
            addTripMember(joinedTripId, memberId, "민지", "MEMBER", "MEMBER")
            val joinedDraft = createSettlement(joinedTripId, "DRAFT", joinedTripAdmin)
            val joinedDraftExpense = occupyExpense(joinedTripId, joinedDraft, payer = joinedTripAdmin)

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            val withdrawnAt = jdbc.queryForObject("SELECT withdrawn_at FROM member WHERE id = ?", Timestamp::class.java, memberId)
            assertSoftly {
                findDeletedAt("trip", tripId) shouldBe withdrawnAt
                findDeletedAt("trip", joinedTripId) shouldBe null
                shouldThrow<BusinessException> { getTripDetailUseCase.get(otherMemberId, tripId) }.errorCode shouldBe
                    CommonErrorCode.NOT_FOUND
                findDeletedAt("settlement", draft) shouldBe withdrawnAt
                findExpenseSettlementId(draftExpense) shouldBe null
                findDeletedAt("settlement", inProgress) shouldBe null
                findExpenseSettlementId(inProgressExpense) shouldBe inProgress
                findDeletedAt("settlement", joinedDraft) shouldBe null
                findExpenseSettlementId(joinedDraftExpense) shouldBe joinedDraft
                listMySettlementsUseCase
                    .list(
                        otherMemberId,
                        null,
                        0,
                        20,
                    ).items
                    .map { it.summary.settlementId to it.summary.status } shouldBe
                    listOf(inProgress to SettlementStatus.IN_PROGRESS)
            }
        }

        test("탈퇴하면 회원이 여러 여행에 저장한 지출 임시저장본을 모두 지우고 다른 참여자의 지출 임시저장본은 남긴다") {
            // given
            val memberId = createMember("GOOGLE")
            val adminMemberId = createMember("GOOGLE")
            val tripId = createTrip()
            val otherTripId = createTrip()
            addTripMember(tripId, adminMemberId, "민지", "ADMIN", "MEMBER")
            addTripMember(tripId, memberId, "지훈", "MEMBER", "MEMBER")
            addTripMember(otherTripId, adminMemberId, "민지", "ADMIN", "MEMBER")
            addTripMember(otherTripId, memberId, "지훈", "MEMBER", "MEMBER")
            createExpenseDraftUseCase.create(memberId, tripId, UUID.randomUUID(), draft())
            createExpenseDraftUseCase.create(memberId, otherTripId, UUID.randomUUID(), draft())
            val adminDraftId = createExpenseDraftUseCase.create(adminMemberId, tripId, UUID.randomUUID(), draft()).expenseDraftId

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            jdbc.queryForList(
                "SELECT id FROM expense_draft WHERE trip_id IN (?, ?)",
                Long::class.java,
                tripId,
                otherTripId,
            ) shouldBe listOf(adminDraftId)
        }

        test("관리자가 탈퇴하면 그 여행의 비로그인 참여자도 탈퇴로 바꾸고 닉네임을 비우며, 관리자가 아닌 여행의 비로그인 참여자는 그대로 둔다") {
            // given
            val adminMemberId = createMember("GOOGLE")
            val otherAdminMemberId = createMember("GOOGLE")
            val administeredTripId = createTrip()
            val joinedTripId = createTrip()
            addTripMember(administeredTripId, adminMemberId, "민지", "ADMIN", "MEMBER")
            val administeredGuestId = addGuest(administeredTripId, "서연")
            addTripMember(joinedTripId, otherAdminMemberId, "하준", "ADMIN", "MEMBER")
            addTripMember(joinedTripId, adminMemberId, "민지", "MEMBER", "MEMBER")
            val joinedGuestId = addGuest(joinedTripId, "도윤")

            // when
            withdrawMemberUseCase.withdraw(adminMemberId, emptySet(), null)

            // then
            assertSoftly {
                findTripMember(administeredGuestId) shouldBe mapOf("status" to "WITHDRAWN", "trip_nickname" to null)
                findTripMember(joinedGuestId) shouldBe mapOf("status" to "GUEST", "trip_nickname" to "도윤")
            }
        }

        test("관리자 탈퇴로 탈퇴한 비로그인 참여자는 뒤에 다른 회원이 탈퇴해도 탈퇴한 사용자 번호가 바뀌지 않는다") {
            // given
            val adminMemberId = createMember("GOOGLE")
            val laterMemberId = createMember("GOOGLE")
            val tripId = createTrip()
            val adminTripMemberId = addTripMember(tripId, adminMemberId, "민지", "ADMIN", "MEMBER")
            val guestId = addGuest(tripId, "서연")
            val laterTripMemberId = addTripMember(tripId, laterMemberId, "하준", "MEMBER", "MEMBER")
            withdrawMemberUseCase.withdraw(adminMemberId, emptySet(), null)
            val namesAfterAdmin = participantNameResolver.displayNames(listOf(tripRepository.findParticipants(tripId)))

            // when
            withdrawMemberUseCase.withdraw(laterMemberId, emptySet(), null)

            // then
            val names = participantNameResolver.displayNames(listOf(tripRepository.findParticipants(tripId)))
            assertSoftly {
                namesAfterAdmin[guestId] shouldBe "탈퇴한 사용자 2"
                names[adminTripMemberId] shouldBe "탈퇴한 사용자 1"
                names[guestId] shouldBe "탈퇴한 사용자 2"
                names[laterTripMemberId] shouldBe "탈퇴한 사용자 3"
            }
        }

        test("나간 회원이 탈퇴하면 나간 시각을 남겨 탈퇴한 사용자 번호를 받고 뒤에 나간 회원의 나간 회원 번호는 바뀌지 않는다") {
            // given
            val adminMemberId = createMember("GOOGLE")
            val earlierLeftMemberId = createMember("GOOGLE")
            val laterLeftMemberId = createMember("GOOGLE")
            val tripId = createTrip()
            addTripMember(tripId, adminMemberId, "민지", "ADMIN", "MEMBER")
            val earlierLeftId = addTripMember(tripId, earlierLeftMemberId, "지훈", "MEMBER", "LEFT")
            val laterLeftId = addTripMember(tripId, laterLeftMemberId, "하준", "MEMBER", "LEFT")
            jdbc.update("UPDATE trip_member SET left_at = '2026-11-09T00:00:00Z'::timestamptz WHERE id = ?", earlierLeftId)
            jdbc.update("UPDATE trip_member SET left_at = '2026-11-10T00:00:00Z'::timestamptz WHERE id = ?", laterLeftId)
            val namesBeforeWithdrawal = participantNameResolver.displayNames(listOf(tripRepository.findParticipants(tripId)))

            // when
            withdrawMemberUseCase.withdraw(earlierLeftMemberId, emptySet(), null)

            // then
            val names = participantNameResolver.displayNames(listOf(tripRepository.findParticipants(tripId)))
            val leftAt = jdbc.queryForObject("SELECT left_at FROM trip_member WHERE id = ?", Timestamp::class.java, earlierLeftId)
            assertSoftly {
                namesBeforeWithdrawal[earlierLeftId] shouldBe "나간 회원 1"
                namesBeforeWithdrawal[laterLeftId] shouldBe "나간 회원 2"
                leftAt?.toInstant() shouldBe Instant.parse("2026-11-09T00:00:00Z")
                names[earlierLeftId] shouldBe "탈퇴한 사용자 1"
                names[laterLeftId] shouldBe "나간 회원 2"
            }
        }

        test("관리자가 탈퇴하면 그 여행의 완료 정산에서 비로그인 참여자의 송금 관계와 부담액도 지우고 결제한 포함 지출과 정산중 정산의 기록은 남긴다") {
            // given
            val adminMemberId = createMember("GOOGLE")
            val tripId = createTrip()
            val admin = addTripMember(tripId, adminMemberId, "민지", "ADMIN", "MEMBER")
            val member = addTripMember(tripId, createMember("GOOGLE"), "하준", "MEMBER", "MEMBER")
            val guest = addGuest(tripId, "서연")

            val completed = createSettlement(tripId, "COMPLETED", admin)
            val guestExpense = includeExpense(tripId, completed, payer = guest, shares = listOf(guest, member))
            val memberExpense = includeExpense(tripId, completed, payer = member, shares = listOf(guest, member))
            saveResult(
                completed,
                "KRW",
                total = 400,
                expenseCount = 2,
                paid = mapOf(guest to 200L, member to 200L),
                shared = mapOf(guest to 200L, member to 200L),
            )
            insertTransfer(tripId, completed, sender = guest, receiver = member)

            val inProgress = createSettlement(tripId, "IN_PROGRESS", admin)
            val inProgressExpense = includeExpense(tripId, inProgress, payer = guest, shares = listOf(guest, member))
            saveResult(
                inProgress,
                "KRW",
                total = 200,
                expenseCount = 1,
                paid = mapOf(guest to 200L),
                shared = mapOf(guest to 100L, member to 100L),
            )
            val inProgressTransfer = insertTransfer(tripId, inProgress, sender = member, receiver = guest)

            // when
            withdrawMemberUseCase.withdraw(adminMemberId, emptySet(), null)

            // then
            assertSoftly {
                findShares(tripId) shouldContainExactlyInAnyOrder
                    listOf(guestExpense to member, memberExpense to member, inProgressExpense to guest, inProgressExpense to member)
                findSnapshotExpenseIds(tripId) shouldContain guestExpense
                findTransferIds(tripId) shouldContainExactlyInAnyOrder listOf(inProgressTransfer)
                findRecordsDeletedAt(completed) shouldNotBe null
                findRecordsDeletedAt(inProgress) shouldBe null
            }
        }

        test("관리자가 탈퇴하면 그 관리자의 여행에 다른 참여자가 저장한 지출 임시저장본도 지운다") {
            // given
            val adminMemberId = createMember("GOOGLE")
            val memberId = createMember("GOOGLE")
            val tripId = createTrip()
            addTripMember(tripId, adminMemberId, "민지", "ADMIN", "MEMBER")
            addTripMember(tripId, memberId, "지훈", "MEMBER", "MEMBER")
            createExpenseDraftUseCase.create(memberId, tripId, UUID.randomUUID(), draft())

            // when
            withdrawMemberUseCase.withdraw(adminMemberId, emptySet(), null)

            // then
            count("SELECT count(*) FROM expense_draft WHERE trip_id = ?", tripId) shouldBe 0
        }

        test("서로의 여행에 지출 임시저장본을 저장한 두 관리자가 동시에 탈퇴해도 교착 없이 둘 다 탈퇴하고 두 여행의 지출 임시저장본을 모두 지운다") {
            // given
            val firstAdminId = createMember("GOOGLE")
            val secondAdminId = createMember("GOOGLE")
            val firstTripId = createTrip()
            val secondTripId = createTrip()
            addTripMember(firstTripId, firstAdminId, "민지", "ADMIN", "MEMBER")
            addTripMember(firstTripId, secondAdminId, "지훈", "MEMBER", "MEMBER")
            addTripMember(secondTripId, secondAdminId, "지훈", "ADMIN", "MEMBER")
            addTripMember(secondTripId, firstAdminId, "민지", "MEMBER", "MEMBER")
            createExpenseDraftUseCase.create(secondAdminId, firstTripId, UUID.randomUUID(), draft())
            createExpenseDraftUseCase.create(firstAdminId, secondTripId, UUID.randomUUID(), draft())
            // 두 탈퇴가 모두 지출 임시저장본을 지우기 직전에 만나게 합니다.
            val barrier = CyclicBarrier(2)
            doAnswer { invocation ->
                barrier.await(10, TimeUnit.SECONDS)
                invocation.callRealMethod()
            }.`when`(expenseDraftRepository).deleteWithdrawnMemberDrafts(anyLong(), anyCollection())
            val executor = Executors.newFixedThreadPool(2)

            // when
            val results =
                try {
                    listOf(firstAdminId, secondAdminId)
                        .map { memberId -> executor.submit { withdrawMemberUseCase.withdraw(memberId, emptySet(), null) } }
                        .map { runCatching { it.get(30, TimeUnit.SECONDS) } }
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                results.map {
                    it
                        .exceptionOrNull()
                        ?.cause
                        ?.javaClass
                        ?.simpleName
                } shouldBe listOf(null, null)
                count("SELECT count(*) FROM expense_draft WHERE trip_id = ?", firstTripId) shouldBe 0
                count("SELECT count(*) FROM expense_draft WHERE trip_id = ?", secondTripId) shouldBe 0
            }
        }

        test("탈퇴 사유를 회원 ID 없이 탈퇴 날짜와 함께 사유마다 저장하고 기타 입력은 기타 사유에만 남긴다") {
            // given
            val memberId = createMember("GOOGLE")
            val otherReasonText = "알림이 너무 많아요 ${UUID.randomUUID()}"

            // when
            withdrawMemberUseCase.withdraw(memberId, setOf(WithdrawalReasonType.NO_FEATURE, WithdrawalReasonType.ETC), otherReasonText)

            // then
            newWithdrawalReasons().map { it - "id" - "withdrawn_on" - "withdrawal_id" } shouldContainExactlyInAnyOrder
                listOf(
                    mapOf("reason" to "NO_FEATURE", "other_reason_text" to null),
                    mapOf("reason" to "ETC", "other_reason_text" to otherReasonText),
                )
            val withdrawnOn =
                jdbc.queryForObject(
                    "SELECT (withdrawn_at AT TIME ZONE 'Asia/Seoul')::date FROM member WHERE id = ?",
                    java.sql.Date::class.java,
                    memberId,
                )
            newWithdrawalReasons().map { it["withdrawn_on"] }.distinct() shouldBe listOf(withdrawnOn)
        }

        test("한 번의 탈퇴에서 고른 사유 행은 같은 탈퇴 단위 ID로 묶고 다른 탈퇴와는 다른 ID를 쓴다") {
            // given
            val memberId = createMember("GOOGLE")
            val otherMemberId = createMember("GOOGLE")

            // when
            withdrawMemberUseCase.withdraw(memberId, setOf(WithdrawalReasonType.NO_FEATURE, WithdrawalReasonType.NO_CURRENCY), null)
            val first = newWithdrawalReasons().map { it["withdrawal_id"] }.toSet()
            withdrawMemberUseCase.withdraw(otherMemberId, setOf(WithdrawalReasonType.NO_FEATURE), null)

            // then
            first.size shouldBe 1
            newWithdrawalReasons().groupBy({ it["withdrawal_id"] }, { it["reason"] }).values.map { it.size } shouldContainExactlyInAnyOrder
                listOf(2, 1)
        }

        test("애플로 가입한 회원이 탈퇴하면 커밋한 뒤 애플 연결 해제를 요청하고 성공하면 저장된 토큰을 지운다") {
            // given
            val memberId = createMember("APPLE")
            appleRefreshTokenRepository.save(memberId, "apple-refresh-token")
            var statusWhenRevoked: String? = null
            doAnswer {
                statusWhenRevoked = findStatus(memberId)
                null
            }.`when`(appleAuthorizationPort).revokeRefreshToken("apple-refresh-token")

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            assertSoftly {
                statusWhenRevoked shouldBe "WITHDRAWN"
                count("SELECT count(*) FROM apple_refresh_token WHERE member_id = ?", memberId) shouldBe 0
            }
        }

        test("애플이 연결 해제를 거절해도 탈퇴는 유지하고 저장된 토큰을 남긴다") {
            // given
            val memberId = createMember("APPLE")
            appleRefreshTokenRepository.save(memberId, "apple-refresh-token")
            doThrow(BusinessException(AuthErrorCode.SOCIAL_PROVIDER_UNAVAILABLE))
                .`when`(appleAuthorizationPort)
                .revokeRefreshToken("apple-refresh-token")

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            assertSoftly {
                findStatus(memberId) shouldBe "WITHDRAWN"
                verify(appleAuthorizationPort).revokeRefreshToken("apple-refresh-token")
                count("SELECT count(*) FROM apple_refresh_token WHERE member_id = ?", memberId) shouldBe 1
            }
        }

        test("카카오로 가입한 회원이 탈퇴하면 커밋한 뒤 지우기 전 카카오 회원번호로 연결을 끊는다") {
            // given
            val memberId = createMember("KAKAO")
            val kakaoUserId = checkNotNull(findSocialProviderUserId(memberId))
            var statusWhenUnlinked: String? = null
            doAnswer {
                statusWhenUnlinked = findStatus(memberId)
                null
            }.`when`(kakaoUnlinkPort).unlink(kakaoUserId)

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            assertSoftly {
                statusWhenUnlinked shouldBe "WITHDRAWN"
                findSocialProviderUserId(memberId) shouldBe null
            }
        }

        test("카카오가 연결 끊기를 거절해도 탈퇴는 유지한다") {
            // given
            val memberId = createMember("KAKAO")
            val kakaoUserId = checkNotNull(findSocialProviderUserId(memberId))
            doThrow(BusinessException(AuthErrorCode.SOCIAL_PROVIDER_UNAVAILABLE)).`when`(kakaoUnlinkPort).unlink(kakaoUserId)

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            assertSoftly {
                findStatus(memberId) shouldBe "WITHDRAWN"
                verify(kakaoUnlinkPort).unlink(kakaoUserId)
            }
        }

        test("카카오가 아닌 소셜 제공자로 가입한 회원이 탈퇴하면 카카오 연결 끊기를 호출하지 않는다") {
            // given
            val memberId = createMember("GOOGLE")

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            verifyNoInteractions(kakaoUnlinkPort)
        }

        test("탈퇴 처리 중 실패하면 모든 변경을 롤백하고 애플 연결 해제와 프로필 이미지 삭제를 하지 않는다") {
            // given
            val memberId = createMember("APPLE")
            appleRefreshTokenRepository.save(memberId, "apple-refresh-token")
            val imageKey = putProfileImage(memberId)
            authTokenCreator.createMemberTokens(memberId)
            doThrow(QueryTimeoutException("참여 정보 변경 실패")).`when`(tripRepository).withdrawMember(anyLong(), anyInstant())

            // when
            shouldThrow<QueryTimeoutException> {
                withdrawMemberUseCase.withdraw(memberId, setOf(WithdrawalReasonType.NO_CURRENCY), null)
            }

            // then
            assertSoftly {
                findStatus(memberId) shouldBe "ACTIVE"
                count("SELECT count(*) FROM auth_session WHERE member_id = ?", memberId) shouldBe 1
                newWithdrawalReasons() shouldBe emptyList()
                verifyNoInteractions(appleAuthorizationPort, kakaoUnlinkPort)
                objectExists(imageKey) shouldBe true
            }
        }

        test("이미 탈퇴한 회원이 다시 요청하면 401로 거절하고 탈퇴 사유를 저장하지 않는다") {
            // given
            val memberId = createMember("GOOGLE")
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // when
            val exception =
                shouldThrow<BusinessException> {
                    withdrawMemberUseCase.withdraw(memberId, setOf(WithdrawalReasonType.NO_CURRENCY), null)
                }

            // then
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
                newWithdrawalReasons() shouldBe emptyList()
            }
        }
    }

    private fun anyInstant(): Instant = org.mockito.ArgumentMatchers.any(Instant::class.java) ?: Instant.EPOCH

    private fun findSocialProviderUserId(memberId: Long): String? =
        jdbc.queryForObject("SELECT social_provider_user_id FROM member WHERE id = ?", String::class.java, memberId)

    private fun createMember(socialProvider: String): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, social_provider_user_id, nickname, marketing_push_agreed_at, " +
                        "marketing_night_push_agreed_at, ocr_agreed_at, status, created_at, updated_at) " +
                        "VALUES (?::auth_provider, ?, '여행하는고래', now(), now(), now(), 'ACTIVE', now(), now()) RETURNING id",
                    Long::class.java,
                    socialProvider,
                    UUID.randomUUID().toString(),
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun putProfileImage(memberId: Long): String {
        val key = "profile-images/$memberId/${UUID.randomUUID()}.png"
        objectStorage.put(key, byteArrayOf(1, 2, 3), "image/png")
        imageKeys.add(key)
        jdbc.update("UPDATE member SET profile_image_key = ? WHERE id = ?", key, memberId)
        return key
    }

    private fun objectExists(key: String): Boolean = runCatching { objectStorage.head(key) }.isSuccess

    private fun createTrip(): Long {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 4, 'CONFIRMED', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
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

    private fun addGuest(
        tripId: Long,
        tripNickname: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, NULL, ?, 'MEMBER', 'GUEST', now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                tripNickname,
            ),
        )

    private fun findTripMember(tripMemberId: Long): Map<String, Any?> =
        jdbc.queryForMap("SELECT status::text AS status, trip_nickname FROM trip_member WHERE id = ?", tripMemberId)

    private fun addManualRate(
        tripId: Long,
        tripMemberId: Long,
    ) {
        jdbc.update(
            "INSERT INTO manual_exchange_rate (trip_id, currency, rate, exchange_date, exchange_method, created_by_trip_member_id, " +
                "created_at, updated_at) VALUES (?, 'USD', 1400, '2026-11-01', 'CASH'::exchange_method, ?, now(), now())",
            tripId,
            tripMemberId,
        )
    }

    private fun createSettlement(
        tripId: Long,
        status: String,
        adminTripMemberId: Long,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, status, settlement_method, settlement_currency, preparation_lock_owner_trip_member_id, " +
                    "created_at, updated_at) VALUES (?, ?::settlement_status, 'SINGLE_CURRENCY', 'KRW', ?, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                status,
                adminTripMemberId,
            ),
        )

    /** 확정할 때처럼 정산 통화 하나의 총액과 참여자 ID별 결제액 [paid]와 부담액 [shared]를 저장합니다. 금액은 통화의 최소 단위 정수입니다. */
    private fun saveResult(
        settlementId: Long,
        currency: String,
        total: Long,
        expenseCount: Int,
        paid: Map<Long, Long>,
        shared: Map<Long, Long>,
    ) {
        settlementRepository.saveSettlementResult(
            totals = listOf(SettlementTotal(settlementId, currency, total, expenseCount)),
            balances =
                (paid.keys + shared.keys).map {
                    SettlementBalance(settlementId, it, currency, paidAmount = paid[it] ?: 0, shareAmount = shared[it] ?: 0)
                },
        )
    }

    /** [payer]가 결제하고 [shares]가 100원씩 부담한 지출을 넣고, 확정할 때처럼 정산의 포함 지출과 부담액 스냅샷으로 복사합니다. */
    private fun includeExpense(
        tripId: Long,
        settlementId: Long,
        payer: Long,
        shares: List<Long>,
    ): Long {
        val amount = 100L * shares.size
        val expenseId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, " +
                        "currency, paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, " +
                        "exchange_rate_source, krw_amount, settlement_id, created_at, updated_at) " +
                        "VALUES (?, ?, '식사', 'EQUAL', ?, 0, ?, 'KRW', '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', ?, ?, now(), now()) " +
                        "RETURNING id",
                    Long::class.java,
                    tripId,
                    UUID.randomUUID(),
                    amount,
                    amount,
                    payer,
                    payer,
                    amount,
                    settlementId,
                ),
            )
        val settlementExpenseId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO settlement_expense (settlement_id, trip_id, expense_id, name, paid_date, payment_method, " +
                        "payer_trip_member_id, currency, amount, exchange_rate, krw_amount, created_at, updated_at) " +
                        "SELECT ?, trip_id, id, name, paid_date, payment_method, payer_trip_member_id, currency, amount, exchange_rate, " +
                        "krw_amount, now(), now() FROM expense WHERE id = ? RETURNING id",
                    Long::class.java,
                    settlementId,
                    expenseId,
                ),
            )
        shares.forEach {
            jdbc.update(
                "INSERT INTO settlement_expense_share (settlement_expense_id, trip_member_id, amount, krw_amount) VALUES (?, ?, 100, 100)",
                settlementExpenseId,
                it,
            )
        }
        return expenseId
    }

    /** [payer]가 결제한 원화 100원 지출을 [settlementId]가 점유하게 넣습니다. 포함 지출 스냅샷은 만들지 않습니다. */
    private fun occupyExpense(
        tripId: Long,
        settlementId: Long,
        payer: Long,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, " +
                    "currency, paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, " +
                    "exchange_rate_source, krw_amount, settlement_id, created_at, updated_at) " +
                    "VALUES (?, ?, '식사', 'EQUAL', 100, 0, 100, 'KRW', '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', 100, ?, now(), now()) " +
                    "RETURNING id",
                Long::class.java,
                tripId,
                UUID.randomUUID(),
                payer,
                payer,
                settlementId,
            ),
        )

    private fun findDeletedAt(
        table: String,
        id: Long,
    ): Timestamp? = jdbc.queryForObject("SELECT deleted_at FROM $table WHERE id = ?", Timestamp::class.java, id)

    private fun findExpenseSettlementId(expenseId: Long): Long? =
        jdbc.queryForObject("SELECT settlement_id FROM expense WHERE id = ?", Long::class.java, expenseId)

    private fun insertTransfer(
        tripId: Long,
        settlementId: Long,
        sender: Long,
        receiver: Long,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO transfer (settlement_id, trip_id, sender_trip_member_id, receiver_trip_member_id, currency, amount, " +
                    "created_at, updated_at) VALUES (?, ?, ?, ?, 'KRW', 100, now(), now()) RETURNING id",
                Long::class.java,
                settlementId,
                tripId,
                sender,
                receiver,
            ),
        )

    /** 여행의 부담액 스냅샷을 (지출 ID, 부담자) 쌍으로 조회합니다. */
    private fun findShares(tripId: Long): List<Pair<Long, Long>> =
        jdbc.query(
            "SELECT se.expense_id, sh.trip_member_id FROM settlement_expense_share sh " +
                "JOIN settlement_expense se ON se.id = sh.settlement_expense_id WHERE se.trip_id = ?",
            { rs, _ -> rs.getLong("expense_id") to rs.getLong("trip_member_id") },
            tripId,
        )

    private fun findSnapshotExpenseIds(tripId: Long): List<Long?> =
        jdbc.queryForList("SELECT expense_id FROM settlement_expense WHERE trip_id = ?", Long::class.java, tripId)

    private fun findTransferIds(tripId: Long): List<Long?> =
        jdbc.queryForList("SELECT id FROM transfer WHERE trip_id = ?", Long::class.java, tripId)

    private fun findBalanceMemberIds(settlementId: Long): List<Long?> =
        jdbc.queryForList("SELECT trip_member_id FROM settlement_balance WHERE settlement_id = ?", Long::class.java, settlementId)

    private fun findRecordsDeletedAt(settlementId: Long): Instant? =
        jdbc.queryForObject("SELECT records_deleted_at FROM settlement WHERE id = ?", Timestamp::class.java, settlementId)?.toInstant()

    private fun findStatus(memberId: Long): String? =
        jdbc.queryForObject("SELECT status::text FROM member WHERE id = ?", String::class.java, memberId)

    private fun count(
        sql: String,
        id: Long,
    ): Long = checkNotNull(jdbc.queryForObject(sql, Long::class.java, id))

    private fun draft(): SaveExpenseDraftCommand =
        SaveExpenseDraftCommand(
            name = "식사",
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

    private fun registerPushToken(
        memberId: Long,
        accessToken: String,
        pushToken: String,
    ) {
        val sessionId = UUID.fromString(SignedJWT.parse(accessToken).jwtClaimsSet.getStringClaim("sid"))
        registerPushTokenUseCase.register(memberId, sessionId, pushToken)
    }

    /** 이 테스트에서 새로 저장한 탈퇴 사유입니다. ID가 무작위라 테스트 전에 있던 ID를 빼서 찾습니다. */
    private fun newWithdrawalReasons(): List<Map<String, Any?>> =
        jdbc
            .queryForList(
                "SELECT id::text AS id, withdrawal_id::text AS withdrawal_id, reason::text AS reason, other_reason_text, withdrawn_on " +
                    "FROM withdrawal_reason",
            ).filterNot { it["id"] in existingWithdrawalReasonIds }
}
