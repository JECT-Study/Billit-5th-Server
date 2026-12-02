package com.ject.module.settlement.infra.persistence

import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.support.IntegrationTestSupport
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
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

        test("정산 준비를 저장하면 정산 방식과 발행 시각은 비워 두고 수정 시각을 기록한다") {
            // given
            val tripId = createTrip()
            val draft =
                Settlement(
                    tripId = tripId,
                    settlementMethod = null,
                    settlementCurrency = null,
                    status = SettlementStatus.DRAFT,
                    preparationLockOwnerTripMemberId = addGuest(tripId),
                    preparationLockToken = UUID.randomUUID(),
                    preparationLockExpiresAt = Instant.parse("2026-11-05T03:15:00Z"),
                )

            // when
            val settlementId = settlementRepository.saveSettlement(draft)

            // then
            jdbc.queryForMap(
                "SELECT settlement_method, created_at, updated_at IS NOT NULL AS audited FROM settlement WHERE id = ?",
                settlementId,
            ) shouldBe
                mapOf("settlement_method" to null, "created_at" to null, "audited" to true)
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
