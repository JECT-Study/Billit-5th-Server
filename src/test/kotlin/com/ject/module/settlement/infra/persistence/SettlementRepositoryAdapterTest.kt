package com.ject.module.settlement.infra.persistence

import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.InvalidDataAccessApiUsageException
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

class SettlementRepositoryAdapterTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var settlementRepository: SettlementRepository

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
        }

        test("정산 준비를 저장하면 준비 소유자, 토큰과 만료 시각을 기록하고 정산 방식, 발행 시각과 삭제 시각은 비워 두며 수정 시각을 기록한다") {
            // given
            val tripId = createTrip()
            val ownerTripMemberId = addGuest(tripId)
            val lockToken = UUID.randomUUID()
            val expiresAt = Instant.parse("2026-11-05T03:15:00Z")
            val draft =
                Settlement(
                    tripId = tripId,
                    settlementMethod = null,
                    settlementCurrency = null,
                    status = SettlementStatus.DRAFT,
                    preparationLockOwnerTripMemberId = ownerTripMemberId,
                    preparationLockToken = lockToken,
                    preparationLockExpiresAt = expiresAt,
                )

            // when
            val settlementId = settlementRepository.saveSettlement(draft)

            // then
            jdbc.queryForMap(
                "SELECT status::text AS status, settlement_method, created_at, deleted_at, preparation_lock_owner_trip_member_id, " +
                    "preparation_lock_token, preparation_lock_expires_at, updated_at IS NOT NULL AS audited FROM settlement WHERE id = ?",
                settlementId,
            ) shouldBe
                mapOf(
                    "status" to "DRAFT",
                    "settlement_method" to null,
                    "created_at" to null,
                    "deleted_at" to null,
                    "preparation_lock_owner_trip_member_id" to ownerTripMemberId,
                    "preparation_lock_token" to lockToken,
                    "preparation_lock_expires_at" to Timestamp.from(expiresAt),
                    "audited" to true,
                )
        }

        test("정산 방식을 바꾸면 그 정산의 정산 방식, 정산 통화와 수정 시각만 바꾸고 준비 잠금과 다른 정산은 그대로 두며, 통화별로 바꾸면 정산 통화를 비운다") {
            // given
            val tripId = createTrip()
            val ownerTripMemberId = addGuest(tripId)
            val lockToken = UUID.randomUUID()
            val expiresAt = Instant.parse("2026-11-05T03:15:00Z")
            val settlementId = insertSettlement(tripId, ownerTripMemberId, lockToken, expiresAt)
            val otherSettlementId = insertSettlement(tripId, ownerTripMemberId, UUID.randomUUID(), expiresAt)
            val otherBefore = findSettlement(otherSettlementId)
            val krwUnifiedAt = Instant.parse("2026-11-05T03:06:00Z")
            val byCurrencyAt = Instant.parse("2026-11-05T03:07:00Z")

            // when
            transactionTemplate.execute {
                settlementRepository.changeSettlementMethod(settlementId, SettlementMethod.SINGLE_CURRENCY, "KRW", krwUnifiedAt)
            }
            val afterKrwUnified = findSettlement(settlementId)
            transactionTemplate.execute {
                settlementRepository.changeSettlementMethod(settlementId, SettlementMethod.BY_CURRENCY, null, byCurrencyAt)
            }
            val afterByCurrency = findSettlement(settlementId)

            // then
            val unchanged =
                mapOf(
                    "status" to "DRAFT",
                    "preparation_lock_owner_trip_member_id" to ownerTripMemberId,
                    "preparation_lock_token" to lockToken,
                    "preparation_lock_expires_at" to Timestamp.from(expiresAt),
                    "deleted_at" to null,
                    "created_at" to null,
                )
            assertSoftly {
                afterKrwUnified shouldBe
                    unchanged +
                    mapOf(
                        "settlement_method" to "SINGLE_CURRENCY",
                        "settlement_currency" to "KRW",
                        "updated_at" to Timestamp.from(krwUnifiedAt),
                    )
                afterByCurrency shouldBe
                    unchanged +
                    mapOf("settlement_method" to "BY_CURRENCY", "settlement_currency" to null, "updated_at" to Timestamp.from(byCurrencyAt))
                findSettlement(otherSettlementId) shouldBe otherBefore
            }
        }

        test("삭제했거나 발행한 정산의 정산 방식을 바꾸려 하면 예외를 던지고 정산을 바꾸지 않는다") {
            // given
            val tripId = createTrip()
            val ownerTripMemberId = addGuest(tripId)
            val expiresAt = Instant.parse("2026-11-05T03:15:00Z")
            val settlementIds =
                mapOf(
                    "삭제함" to insertSettlement(tripId, ownerTripMemberId, UUID.randomUUID(), expiresAt, deleted = true),
                    "발행함" to insertSettlement(tripId, ownerTripMemberId, UUID.randomUUID(), expiresAt, status = "IN_PROGRESS"),
                )
            val before = settlementIds.mapValues { (_, id) -> findSettlement(id) }

            // when
            // @Repository의 IllegalStateException은 Spring이 InvalidDataAccessApiUsageException으로 바꿔 전달합니다.
            val causes =
                settlementIds.mapValues { (_, settlementId) ->
                    shouldThrow<InvalidDataAccessApiUsageException> {
                        transactionTemplate.execute {
                            settlementRepository.changeSettlementMethod(
                                settlementId,
                                SettlementMethod.SINGLE_CURRENCY,
                                "KRW",
                                Instant.parse("2026-11-05T03:06:00Z"),
                            )
                        }
                    }.cause is IllegalStateException
                }

            // then
            assertSoftly {
                causes shouldBe settlementIds.mapValues { true }
                settlementIds.mapValues { (_, id) -> findSettlement(id) } shouldBe before
            }
        }
    }

    private fun findSettlement(settlementId: Long): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT status::text AS status, settlement_method::text AS settlement_method, settlement_currency, " +
                "preparation_lock_owner_trip_member_id, preparation_lock_token, preparation_lock_expires_at, deleted_at, created_at, " +
                "updated_at FROM settlement WHERE id = ?",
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
                if (deleted) Timestamp.from(Instant.parse("2026-11-05T03:01:00Z")) else null,
            ),
        )

    /** 테스트가 끝나면 지웁니다. 정산의 외래 키를 채우려고 여행 생성 API 대신 DB에 바로 넣습니다. */
    private fun createTrip(): Long {
        val key = UUID.randomUUID()
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 3, 'CONFIRMED', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    key.toString().replace("-", "").take(20),
                    key,
                ),
            )
        tripIds.add(id)
        return id
    }

    private fun addGuest(tripId: Long): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, '서연', 'MEMBER', 'GUEST', now(), now()) RETURNING id",
                Long::class.java,
                tripId,
            ),
        )
}
