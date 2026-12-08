package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.StartSettlementPreparationCommand
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

class GetSettlementPreparationUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var getSettlementPreparationUseCase: GetSettlementPreparationUseCase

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

        test("준비를 시작한 관리자가 같은 토큰으로 조회하면 대상 지출과 만료 시각을 받고 토큰과 만료 시각은 바뀌지 않는다") {
            // given
            val trip = createTrip()
            val expenseIds = listOf(insertExpense(trip), insertExpense(trip))
            val started =
                startSettlementPreparationUseCase.start(
                    trip.adminMemberId,
                    trip.tripId,
                    StartSettlementPreparationCommand.Explicit(expenseIds.reversed()),
                )

            // when
            val preparation = getSettlementPreparationUseCase.get(trip.adminMemberId, trip.tripId, started.settlementId, started.lockToken)

            // then
            assertSoftly {
                preparation.settlementId shouldBe started.settlementId
                preparation.expenseIds shouldBe expenseIds.sorted()
                preparation.expiresAt shouldBe started.expiresAt
                findLock(started.settlementId) shouldBe
                    mapOf("preparation_lock_token" to started.lockToken, "preparation_lock_expires_at" to Timestamp.from(started.expiresAt))
            }
        }

        test("아직 미리보기를 하지 않았으면 정산 방식 없이, 미리보기를 했으면 저장한 정산 방식으로 조회한다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val future = Instant.now().plusSeconds(600)
            val notPreviewed = insertSettlement(trip.tripId, trip.adminId, token = token, expiresAt = future)
            val krwUnified = insertSettlement(trip.tripId, trip.adminId, token = token, expiresAt = future)
            val byCurrency = insertSettlement(trip.tripId, trip.adminId, token = token, expiresAt = future)
            jdbc.update("UPDATE settlement SET settlement_method = 'SINGLE_CURRENCY', settlement_currency = 'KRW' WHERE id = ?", krwUnified)
            jdbc.update("UPDATE settlement SET settlement_method = 'BY_CURRENCY' WHERE id = ?", byCurrency)

            // when
            val methods =
                listOf(notPreviewed, krwUnified, byCurrency).map {
                    getSettlementPreparationUseCase.get(trip.adminMemberId, trip.tripId, it, token).settlementMethod
                }

            // then
            methods shouldBe listOf(null, SettlementMethod.SINGLE_CURRENCY, SettlementMethod.BY_CURRENCY)
        }

        test("토큰이 다르거나, 다른 참여자가 시작했거나, 만료됐거나, 논리 삭제됐거나, DRAFT가 아니면 409로 거절한다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val future = Instant.now().plusSeconds(600)
            val cases =
                mapOf(
                    "다른 토큰" to insertSettlement(trip.tripId, trip.adminId, token = UUID.randomUUID(), expiresAt = future),
                    "다른 참여자가 시작" to insertSettlement(trip.tripId, trip.recorderId, token = token, expiresAt = future),
                    "만료됨" to insertSettlement(trip.tripId, trip.adminId, token = token, expiresAt = Instant.now().minusSeconds(1)),
                    "논리 삭제됨" to insertSettlement(trip.tripId, trip.adminId, token = token, expiresAt = future, deleted = true),
                    "발행됨" to insertSettlement(trip.tripId, trip.adminId, token = token, expiresAt = future, status = "IN_PROGRESS"),
                )

            // when
            val failures =
                cases.mapValues { (_, settlementId) ->
                    shouldThrow<BusinessException> {
                        getSettlementPreparationUseCase.get(trip.adminMemberId, trip.tripId, settlementId, token)
                    }.errorCode
                }

            // then
            failures shouldBe cases.mapValues { SettlementErrorCode.PREPARATION_INVALID }
        }

        test("여행이나 정산이 없거나 다른 여행의 정산이면 404, 관리자가 아니면 403으로 거절한다") {
            // given
            val trip = createTrip()
            val otherTrip = createTrip()
            val token = UUID.randomUUID()
            val future = Instant.now().plusSeconds(600)
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token = token, expiresAt = future)
            val otherTripSettlementId = insertSettlement(otherTrip.tripId, otherTrip.adminId, token = token, expiresAt = future)

            // when
            val failures =
                mapOf(
                    "없는 여행" to Triple(trip.adminMemberId, Long.MAX_VALUE, settlementId),
                    "없는 정산" to Triple(trip.adminMemberId, trip.tripId, Long.MAX_VALUE),
                    "다른 여행의 정산" to Triple(trip.adminMemberId, trip.tripId, otherTripSettlementId),
                    "관리자가 아닌 참여자" to Triple(trip.recorderMemberId, trip.tripId, settlementId),
                    "다른 여행의 관리자" to Triple(otherTrip.adminMemberId, trip.tripId, settlementId),
                ).mapValues { (_, request) ->
                    shouldThrow<BusinessException> {
                        getSettlementPreparationUseCase.get(request.first, request.second, request.third, token)
                    }.errorCode
                }

            // then
            failures shouldBe
                mapOf(
                    "없는 여행" to CommonErrorCode.NOT_FOUND,
                    "없는 정산" to CommonErrorCode.NOT_FOUND,
                    "다른 여행의 정산" to CommonErrorCode.NOT_FOUND,
                    "관리자가 아닌 참여자" to CommonErrorCode.FORBIDDEN,
                    "다른 여행의 관리자" to CommonErrorCode.FORBIDDEN,
                )
        }
    }

    private fun findLock(settlementId: Long): Map<String, Any?> =
        jdbc.queryForMap("SELECT preparation_lock_token, preparation_lock_expires_at FROM settlement WHERE id = ?", settlementId)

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
                    "preparation_lock_expires_at, deleted_at, updated_at) VALUES (?, ?::settlement_status, ?, ?, ?, ?, now()) RETURNING id",
                Long::class.java,
                tripId,
                status,
                ownerTripMemberId,
                token,
                Timestamp.from(expiresAt),
                if (deleted) Timestamp.from(Instant.now().minusSeconds(60)) else null,
            ),
        )

    private fun insertExpense(trip: TripFixture): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, currency, " +
                    "paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, exchange_rate_source, " +
                    "krw_amount, created_at, updated_at) " +
                    "VALUES (?, ?, '식사', 'EQUAL', 12000, 0, 12000, 'KRW', '2026-11-05', ?, ?, 'CARD', 1, 'MANUAL', 12000, now(), now()) " +
                    "RETURNING id",
                Long::class.java,
                trip.tripId,
                UUID.randomUUID(),
                trip.recorderId,
                trip.recorderId,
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
