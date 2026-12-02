package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.StartSettlementPreparationCommand
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.springframework.beans.factory.annotation.Autowired
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

class CancelSettlementPreparationUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var cancelSettlementPreparationUseCase: CancelSettlementPreparationUseCase

    @Autowired
    private lateinit var startSettlementPreparationUseCase: StartSettlementPreparationUseCase

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id -> jdbc.update("DELETE FROM member WHERE id = ?", id) }
            memberIds.clear()
        }

        test("시작한 관리자가 같은 토큰으로 취소하면 지출 점유를 풀고 DRAFT를 지우지 않고 논리 삭제하며, 풀린 지출로 다시 시작할 수 있다") {
            // given
            val trip = createTrip()
            val expenseIds = listOf(insertExpense(trip), insertExpense(trip))
            val expenseUpdatedAt = expenseIds.map { findExpenseUpdatedAt(it) }
            val started = startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(expenseIds))
            val settlementUpdatedAt = findSettlement(started.settlementId)["updated_at"]

            // when
            cancelSettlementPreparationUseCase.cancel(trip.adminMemberId, trip.tripId, started.settlementId, started.lockToken)

            // then
            val settlement = findSettlement(started.settlementId)
            assertSoftly {
                settlement["status"] shouldBe "DRAFT"
                settlement["deleted_at"].shouldNotBeNull()
                settlement["updated_at"] shouldBe settlement["deleted_at"]
                settlement["updated_at"] shouldNotBe settlementUpdatedAt
                expenseIds.map { findExpenseSettlementId(it) } shouldBe listOf(null, null)
                expenseIds.map { findExpenseUpdatedAt(it) } shouldBe expenseUpdatedAt
                startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(expenseIds)).expenseIds shouldBe
                    expenseIds
            }
        }

        test("만료됐지만 정리되지 않은 준비도 같은 토큰으로 취소하면 점유를 풀고 논리 삭제한다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().minusSeconds(60))
            val expenseId = insertExpense(trip, settlementId)

            // when
            cancelSettlementPreparationUseCase.cancel(trip.adminMemberId, trip.tripId, settlementId, token)

            // then
            assertSoftly {
                findExpenseSettlementId(expenseId) shouldBe null
                findSettlement(settlementId)["deleted_at"].shouldNotBeNull()
            }
        }

        test("이미 취소한 준비에 같은 토큰으로 다시 취소하면 성공으로 끝내고, 그 사이 새 준비가 점유한 지출은 풀지 않는다") {
            // given
            val trip = createTrip()
            val expenseId = insertExpense(trip)
            val old = startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(listOf(expenseId)))
            cancelSettlementPreparationUseCase.cancel(trip.adminMemberId, trip.tripId, old.settlementId, old.lockToken)
            val deletedAt = findSettlement(old.settlementId)["deleted_at"]
            val newer = startSettlementPreparationUseCase.start(trip.adminMemberId, trip.tripId, explicit(listOf(expenseId)))

            // when
            shouldNotThrowAny {
                cancelSettlementPreparationUseCase.cancel(trip.adminMemberId, trip.tripId, old.settlementId, old.lockToken)
            }

            // then
            assertSoftly {
                findSettlement(old.settlementId)["deleted_at"] shouldBe deletedAt
                findExpenseSettlementId(expenseId) shouldBe newer.settlementId
                findSettlement(newer.settlementId)["deleted_at"] shouldBe null
            }
        }

        test("발행됐거나 토큰이 다르거나 요청한 관리자가 시작한 준비가 아니면 409로 거절하고 점유와 삭제 시각을 그대로 둔다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val cases =
                mapOf(
                    "발행됨" to insertSettlement(trip.tripId, trip.adminId, token, valid, status = "IN_PROGRESS"),
                    "정산 완료" to insertSettlement(trip.tripId, trip.adminId, token, valid, status = "COMPLETED"),
                    "발행 뒤 취소" to insertSettlement(trip.tripId, trip.adminId, token, valid, status = "CANCELED"),
                    "토큰이 다름" to insertSettlement(trip.tripId, trip.adminId, UUID.randomUUID(), valid),
                    "관리자를 넘기기 전 다른 참여자가 시작함" to insertSettlement(trip.tripId, trip.recorderId, token, valid),
                    "토큰이 다른 삭제된 준비" to insertSettlement(trip.tripId, trip.adminId, UUID.randomUUID(), valid, deleted = true),
                    "다른 참여자가 시작한 같은 토큰의 삭제된 준비" to insertSettlement(trip.tripId, trip.recorderId, token, valid, deleted = true),
                )
            val expenseIds = cases.mapValues { (_, settlementId) -> insertExpense(trip, settlementId) }
            val before = cases.mapValues { (_, id) -> findSettlement(id) }

            // when
            val failures =
                cases.mapValues { (_, settlementId) ->
                    shouldThrow<BusinessException> {
                        cancelSettlementPreparationUseCase.cancel(trip.adminMemberId, trip.tripId, settlementId, token)
                    }.errorCode
                }

            // then
            assertSoftly {
                failures shouldBe cases.mapValues { SettlementErrorCode.PREPARATION_INVALID }
                cases.mapValues { (_, id) -> findSettlement(id) } shouldBe before
                expenseIds.mapValues { (_, id) -> findExpenseSettlementId(id) } shouldBe cases
            }
        }

        test("여행이 없거나 정산이 없거나 다른 여행의 정산이면 404, 관리자가 아니면 403으로 거절한다") {
            // given
            val trip = createTrip()
            val otherTrip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            val otherTripSettlementId = insertSettlement(otherTrip.tripId, otherTrip.adminId, token, Instant.now().plusSeconds(180))

            // when
            val failures =
                mapOf(
                    "없는 여행" to Triple(trip.adminMemberId, Long.MAX_VALUE, settlementId),
                    "없는 정산" to Triple(trip.adminMemberId, trip.tripId, Long.MAX_VALUE),
                    "다른 여행의 정산" to Triple(trip.adminMemberId, trip.tripId, otherTripSettlementId),
                    "관리자가 아닌 참여자" to Triple(trip.recorderMemberId, trip.tripId, settlementId),
                ).mapValues { (_, request) ->
                    shouldThrow<BusinessException> {
                        cancelSettlementPreparationUseCase.cancel(request.first, request.second, request.third, token)
                    }.errorCode
                }

            // then
            assertSoftly {
                failures shouldBe
                    mapOf(
                        "없는 여행" to CommonErrorCode.NOT_FOUND,
                        "없는 정산" to CommonErrorCode.NOT_FOUND,
                        "다른 여행의 정산" to CommonErrorCode.NOT_FOUND,
                        "관리자가 아닌 참여자" to CommonErrorCode.FORBIDDEN,
                    )
                findSettlement(settlementId)["deleted_at"] shouldBe null
            }
        }
    }

    private fun explicit(expenseIds: List<Long>): StartSettlementPreparationCommand = StartSettlementPreparationCommand.Explicit(expenseIds)

    private fun findSettlement(settlementId: Long): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT status::text AS status, preparation_lock_token, preparation_lock_expires_at, deleted_at, updated_at " +
                "FROM settlement WHERE id = ?",
            settlementId,
        )

    private fun findExpenseSettlementId(expenseId: Long): Long? =
        jdbc.queryForObject("SELECT settlement_id FROM expense WHERE id = ?", Long::class.java, expenseId)

    private fun findExpenseUpdatedAt(expenseId: Long): Timestamp? =
        jdbc.queryForObject("SELECT updated_at FROM expense WHERE id = ?", Timestamp::class.java, expenseId)

    /** 기록자가 [TripFixture.recorderId]인 지출을 바로 넣습니다. 수정 시각은 1시간 전으로 둡니다. */
    private fun insertExpense(
        trip: TripFixture,
        settlementId: Long? = null,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, currency, " +
                    "paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, exchange_rate_source, " +
                    "krw_amount, settlement_id, created_at, updated_at) " +
                    "VALUES (?, ?, '식사', 'EQUAL', 12000, 0, 12000, 'KRW', '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', 12000, ?, " +
                    "now() - interval '1 hour', now() - interval '1 hour') RETURNING id",
                Long::class.java,
                trip.tripId,
                UUID.randomUUID(),
                trip.recorderId,
                trip.recorderId,
                settlementId,
            ),
        )

    /** 수정 시각은 1시간 전으로 둡니다. */
    private fun insertSettlement(
        tripId: Long,
        ownerTripMemberId: Long,
        token: UUID,
        expiresAt: Instant,
        deleted: Boolean = false,
        status: String = "DRAFT",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, status, preparation_lock_owner_trip_member_id, preparation_lock_token, " +
                    "preparation_lock_expires_at, deleted_at, updated_at) " +
                    "VALUES (?, ?::settlement_status, ?, ?, ?, ?, now() - interval '1 hour') RETURNING id",
                Long::class.java,
                tripId,
                status,
                ownerTripMemberId,
                token,
                Timestamp.from(expiresAt),
                if (deleted) Timestamp.from(Instant.now().minusSeconds(60)) else null,
            ),
        )

    private fun createTrip(): TripFixture {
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
        val adminMemberId = createMember()
        val recorderMemberId = createMember()
        return TripFixture(
            tripId = tripId,
            adminMemberId = adminMemberId,
            adminId = addTripMember(tripId, adminMemberId, "민지", "ADMIN"),
            recorderMemberId = recorderMemberId,
            recorderId = addTripMember(tripId, recorderMemberId, "지훈", "MEMBER"),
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
                    "VALUES (?, ?, ?, ?::trip_member_role, 'MEMBER', now(), now()) RETURNING id",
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
        val recorderMemberId: Long,
        val recorderId: Long,
    )
}
