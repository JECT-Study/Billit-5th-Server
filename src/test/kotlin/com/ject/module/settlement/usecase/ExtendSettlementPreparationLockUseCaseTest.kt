package com.ject.module.settlement.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.settlement.domain.SettlementErrorCode
import com.ject.module.settlement.domain.SettlementPreparationResult
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

class ExtendSettlementPreparationLockUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var extendSettlementPreparationLockUseCase: ExtendSettlementPreparationLockUseCase

    @Autowired
    private lateinit var dataSource: DataSource

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id -> jdbc.update("DELETE FROM member WHERE id = ?", id) }
            memberIds.clear()
        }

        test("시작한 관리자가 같은 토큰으로 만료 전에 연장하면 만료 시각을 현재 시각+10분(초 단위로 내림)으로 늦추고 수정 시각은 그대로 둔다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            val updatedAt = findSettlement(settlementId)["updated_at"]
            val before = Instant.now()

            // when
            val expiresAt = extendSettlementPreparationLockUseCase.extend(trip.adminMemberId, trip.tripId, settlementId, token)

            // then
            val after = Instant.now()
            assertSoftly {
                expiresAt shouldBe expiresAt.truncatedTo(ChronoUnit.SECONDS)
                expiresAt shouldBeGreaterThan before.plus(SettlementPreparationResult.DURATION).minusSeconds(1)
                expiresAt shouldBeLessThanOrEqualTo after.plus(SettlementPreparationResult.DURATION)
                findSettlement(settlementId) shouldBe
                    mapOf(
                        "preparation_lock_token" to token,
                        "preparation_lock_expires_at" to Timestamp.from(expiresAt),
                        "deleted_at" to null,
                        "updated_at" to updatedAt,
                    )
            }
        }

        test("기존 만료 시각이 현재 시각+10분보다 늦으면 만료 시각을 당기지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val later =
                Instant
                    .now()
                    .plus(SettlementPreparationResult.DURATION)
                    .plusSeconds(60)
                    .truncatedTo(ChronoUnit.SECONDS)
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, later)

            // when
            val expiresAt = extendSettlementPreparationLockUseCase.extend(trip.adminMemberId, trip.tripId, settlementId, token)

            // then
            assertSoftly {
                expiresAt shouldBe later
                findSettlement(settlementId)["preparation_lock_expires_at"] shouldBe Timestamp.from(later)
            }
        }

        test("만료됐거나 삭제됐거나 발행됐거나 토큰이 다르거나 요청한 관리자가 시작한 준비가 아니면 409로 거절하고 만료 시각과 삭제 시각을 바꾸지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val valid = Instant.now().plusSeconds(180)
            val cases =
                mapOf(
                    "만료됨" to insertSettlement(trip.tripId, trip.adminId, token, Instant.now().minusSeconds(1)),
                    "삭제됨" to insertSettlement(trip.tripId, trip.adminId, token, valid, deleted = true),
                    "발행됨" to insertSettlement(trip.tripId, trip.adminId, token, valid, status = "IN_PROGRESS"),
                    "토큰이 다름" to insertSettlement(trip.tripId, trip.adminId, UUID.randomUUID(), valid),
                    "관리자를 넘기기 전 다른 참여자가 시작함" to insertSettlement(trip.tripId, trip.recorderId, token, valid),
                )
            val before = cases.mapValues { (_, id) -> findSettlement(id) }

            // when
            val failures =
                cases.mapValues { (_, settlementId) ->
                    shouldThrow<BusinessException> {
                        extendSettlementPreparationLockUseCase.extend(trip.adminMemberId, trip.tripId, settlementId, token)
                    }.errorCode
                }

            // then
            assertSoftly {
                failures shouldBe cases.mapValues { SettlementErrorCode.PREPARATION_INVALID }
                cases.mapValues { (_, id) -> findSettlement(id) } shouldBe before
            }
        }

        test("여행이 없거나 삭제됐거나 정산이 없거나 다른 여행의 정산이면 404, 관리자가 아니면 403으로 거절한다") {
            // given
            val trip = createTrip()
            val otherTrip = createTrip()
            val deletedTrip = createTrip()
            val deletedTripSettlementId =
                insertSettlement(deletedTrip.tripId, deletedTrip.adminId, UUID.randomUUID(), Instant.now().plusSeconds(180))
            jdbc.update("UPDATE trip SET deleted_at = now() WHERE id = ?", deletedTrip.tripId)
            val token = UUID.randomUUID()
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, Instant.now().plusSeconds(180))
            val otherTripSettlementId = insertSettlement(otherTrip.tripId, otherTrip.adminId, token, Instant.now().plusSeconds(180))

            // when
            val failures =
                mapOf(
                    "없는 여행" to Triple(trip.adminMemberId, Long.MAX_VALUE, settlementId),
                    "삭제된 여행" to Triple(deletedTrip.adminMemberId, deletedTrip.tripId, deletedTripSettlementId),
                    "없는 정산" to Triple(trip.adminMemberId, trip.tripId, Long.MAX_VALUE),
                    "다른 여행의 정산" to Triple(trip.adminMemberId, trip.tripId, otherTripSettlementId),
                    "관리자가 아닌 참여자" to Triple(trip.recorderMemberId, trip.tripId, settlementId),
                ).mapValues { (_, request) ->
                    shouldThrow<BusinessException> {
                        extendSettlementPreparationLockUseCase.extend(request.first, request.second, request.third, token)
                    }.errorCode
                }

            // then
            failures shouldBe
                mapOf(
                    "없는 여행" to CommonErrorCode.NOT_FOUND,
                    "삭제된 여행" to CommonErrorCode.NOT_FOUND,
                    "없는 정산" to CommonErrorCode.NOT_FOUND,
                    "다른 여행의 정산" to CommonErrorCode.NOT_FOUND,
                    "관리자가 아닌 참여자" to CommonErrorCode.FORBIDDEN,
                )
        }

        test("다른 요청이 정산 행을 잠그고 준비를 정리하면 연장은 행 잠금을 기다린 뒤 409로 거절하고 만료 시각을 바꾸지 않는다") {
            // given
            val trip = createTrip()
            val token = UUID.randomUUID()
            val expiresAt = Instant.now().plusSeconds(180).truncatedTo(ChronoUnit.SECONDS)
            val settlementId = insertSettlement(trip.tripId, trip.adminId, token, expiresAt)
            val executor = Executors.newSingleThreadExecutor()

            // when
            // 만료 정리와 같은 순서(정산 행 잠금, 논리 삭제)를 다른 연결에서 실행하고 연장이 행 잠금을 기다리는 동안 커밋합니다.
            val failure =
                try {
                    val future =
                        dataSource.connection.use { connection ->
                            connection.autoCommit = false
                            connection.createStatement().use { it.execute("SELECT id FROM settlement WHERE id = $settlementId FOR UPDATE") }
                            val future =
                                executor.submit(
                                    Callable {
                                        extendSettlementPreparationLockUseCase.extend(
                                            trip.adminMemberId,
                                            trip.tripId,
                                            settlementId,
                                            token,
                                        )
                                    },
                                )
                            awaitLockWait()
                            connection.createStatement().use {
                                it.executeUpdate("UPDATE settlement SET deleted_at = now(), updated_at = now() WHERE id = $settlementId")
                            }
                            connection.commit()
                            future
                        }
                    shouldThrow<ExecutionException> { future.get(20, TimeUnit.SECONDS) }.cause as BusinessException
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                failure.errorCode shouldBe SettlementErrorCode.PREPARATION_INVALID
                findSettlement(settlementId)["preparation_lock_expires_at"] shouldBe Timestamp.from(expiresAt)
            }
        }
    }

    private fun awaitLockWait() {
        val deadline = Instant.now().plusSeconds(10)
        while (jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Long::class.java) == 0L) {
            check(Instant.now().isBefore(deadline)) { "행 잠금을 기다리는 요청이 없습니다." }
            Thread.sleep(20)
        }
    }

    private fun findSettlement(settlementId: Long): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT preparation_lock_token, preparation_lock_expires_at, deleted_at, updated_at FROM settlement WHERE id = ?",
            settlementId,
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
