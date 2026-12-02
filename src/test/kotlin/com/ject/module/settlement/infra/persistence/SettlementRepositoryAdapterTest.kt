package com.ject.module.settlement.infra.persistence

import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.support.IntegrationTestSupport
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

class SettlementRepositoryAdapterTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var settlementRepository: SettlementRepository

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
    }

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
