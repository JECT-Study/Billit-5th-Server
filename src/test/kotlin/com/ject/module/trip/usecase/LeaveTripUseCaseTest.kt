package com.ject.module.trip.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.expense.domain.SplitType
import com.ject.module.expense.usecase.CreateExpenseDraftUseCase
import com.ject.module.member.usecase.WithdrawMemberUseCase
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.mockito.ArgumentMatchers.anyCollection
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.datasource.DataSourceUtils
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource

class LeaveTripUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var leaveTripUseCase: LeaveTripUseCase

    @Autowired
    private lateinit var createExpenseDraftUseCase: CreateExpenseDraftUseCase

    @Autowired
    private lateinit var withdrawMemberUseCase: WithdrawMemberUseCase

    @MockitoSpyBean
    private lateinit var expenseDraftRepository: ExpenseDraftRepository

    @Autowired
    private lateinit var dataSource: DataSource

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

        test("회원이 여행을 나가면 그 회원이 이 여행에 저장한 지출 임시저장본만 지우고 다른 참여자와 다른 여행의 지출 임시저장본은 남긴다") {
            // given
            val adminMemberId = createMember()
            val memberId = createMember()
            val tripId = createTrip()
            val otherTripId = createTrip()
            addTripMember(tripId, adminMemberId, "민지", "ADMIN")
            addTripMember(tripId, memberId, "지훈", "MEMBER")
            addTripMember(otherTripId, adminMemberId, "민지", "ADMIN")
            addTripMember(otherTripId, memberId, "지훈", "MEMBER")
            createExpenseDraftUseCase.create(memberId, tripId, UUID.randomUUID(), draft())
            val adminDraftId = createExpenseDraftUseCase.create(adminMemberId, tripId, UUID.randomUUID(), draft()).expenseDraftId
            val otherTripDraftId = createExpenseDraftUseCase.create(memberId, otherTripId, UUID.randomUUID(), draft()).expenseDraftId

            // when
            leaveTripUseCase.leave(memberId, tripId)

            // then
            assertSoftly {
                jdbc.queryForObject(
                    "SELECT status::text FROM trip_member WHERE trip_id = ? AND member_id = ?",
                    String::class.java,
                    tripId,
                    memberId,
                ) shouldBe "LEFT"
                jdbc.queryForList(
                    "SELECT id FROM expense_draft WHERE trip_id IN (?, ?)",
                    Long::class.java,
                    tripId,
                    otherTripId,
                ) shouldContainExactlyInAnyOrder listOf(adminDraftId, otherTripDraftId)
            }
        }

        test("관리자가 여행을 나가려 하면 403으로 거절하고 관리자가 이 여행에 저장한 지출 임시저장본을 남긴다") {
            // given
            val adminMemberId = createMember()
            val tripId = createTrip()
            addTripMember(tripId, adminMemberId, "민지", "ADMIN")
            val adminDraftId = createExpenseDraftUseCase.create(adminMemberId, tripId, UUID.randomUUID(), draft()).expenseDraftId

            // when
            val left = runCatching { leaveTripUseCase.leave(adminMemberId, tripId) }

            // then
            assertSoftly {
                (left.exceptionOrNull() as? BusinessException)?.errorCode shouldBe CommonErrorCode.FORBIDDEN
                jdbc.queryForList("SELECT id FROM expense_draft WHERE trip_id = ?", Long::class.java, tripId) shouldBe listOf(adminDraftId)
                jdbc.queryForObject(
                    "SELECT status::text FROM trip_member WHERE trip_id = ? AND member_id = ?",
                    String::class.java,
                    tripId,
                    adminMemberId,
                ) shouldBe "MEMBER"
            }
        }

        test("같은 회원의 탈퇴가 지출 임시저장본을 지우고 커밋하기 전에 나가기가 오면 탈퇴를 기다렸다가 403으로 거절하고 탈퇴한 참여 정보를 덮어쓰지 않는다") {
            // given
            val adminMemberId = createMember()
            val memberId = createMember()
            val tripId = createTrip()
            addTripMember(tripId, adminMemberId, "민지", "ADMIN")
            addTripMember(tripId, memberId, "지훈", "MEMBER")
            createExpenseDraftUseCase.create(memberId, tripId, UUID.randomUUID(), draft())
            val deleted = CountDownLatch(1)
            val release = CountDownLatch(1)
            val withdrawPid = AtomicInteger()
            // 탈퇴가 회원의 지출 임시저장본 행을 잠가 지운 뒤, 참여 정보를 바꾸기 전에 멈춥니다.
            doAnswer { invocation ->
                val deletedCount = invocation.callRealMethod()
                withdrawPid.set(currentBackendPid())
                deleted.countDown()
                release.await(20, TimeUnit.SECONDS)
                deletedCount
            }.`when`(expenseDraftRepository).deleteWithdrawnMemberDrafts(anyLong(), anyCollection())
            val executor = Executors.newFixedThreadPool(2)

            // when
            val (withdrawn, left) =
                try {
                    val withdraw = executor.submit(Callable { withdrawMemberUseCase.withdraw(memberId, emptySet(), null) })
                    check(deleted.await(10, TimeUnit.SECONDS)) { "탈퇴가 지출 임시저장본을 지우지 않았습니다." }
                    val leave = executor.submit(Callable { leaveTripUseCase.leave(memberId, tripId) })
                    awaitLockWaiters(withdrawPid.get())
                    release.countDown()
                    runCatching { withdraw.get(20, TimeUnit.SECONDS) } to runCatching { leave.get(20, TimeUnit.SECONDS) }
                } finally {
                    release.countDown()
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                withdrawn.exceptionOrNull() shouldBe null
                (left.exceptionOrNull()?.cause as? BusinessException)?.errorCode shouldBe CommonErrorCode.FORBIDDEN
                jdbc.queryForMap(
                    "SELECT status::text AS status, trip_nickname FROM trip_member WHERE trip_id = ? AND member_id = ?",
                    tripId,
                    memberId,
                ) shouldBe mapOf("status" to "WITHDRAWN", "trip_nickname" to null)
                jdbc.queryForObject(
                    "SELECT count(*) FROM expense_draft WHERE trip_id = ?",
                    Long::class.java,
                    tripId,
                ) shouldBe 0L
            }
        }
    }

    /** 지금 스레드의 트랜잭션이 쓰는 DB 연결의 PostgreSQL 백엔드 프로세스 ID입니다. */
    private fun currentBackendPid(): Int {
        val connection = DataSourceUtils.getConnection(dataSource)
        try {
            check(DataSourceUtils.isConnectionTransactional(connection, dataSource)) { "탈퇴 트랜잭션의 연결이 아닙니다." }
            return connection.createStatement().use { statement ->
                statement.executeQuery("SELECT pg_backend_pid()").use {
                    it.next()
                    it.getInt(1)
                }
            }
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource)
        }
    }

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
    ) {
        jdbc.update(
            "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?::trip_member_role, 'MEMBER'::trip_member_status, now(), now())",
            tripId,
            memberId,
            tripNickname,
            role,
        )
    }
}
