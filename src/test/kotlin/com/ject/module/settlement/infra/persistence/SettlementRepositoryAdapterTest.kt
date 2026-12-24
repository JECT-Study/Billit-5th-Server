package com.ject.module.settlement.infra.persistence

import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.Transfer
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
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

        test("정산을 발행하면 상태, 발행 시각과 수정 시각을 기록하고 만료 시각을 비우며, 정산 방식과 준비 잠금 소유자, 토큰과 다른 정산은 그대로 두고 만료된 준비 조회에서 빠진다") {
            // given
            val tripId = createTrip()
            val ownerTripMemberId = addGuest(tripId)
            val expiresAt = Instant.parse("2026-11-05T03:15:00Z")
            val tokens = mapOf(SettlementStatus.IN_PROGRESS to UUID.randomUUID(), SettlementStatus.COMPLETED to UUID.randomUUID())
            val settlementIds = tokens.mapValues { (_, token) -> insertSettlement(tripId, ownerTripMemberId, token, expiresAt) }
            val otherSettlementId = insertSettlement(tripId, ownerTripMemberId, UUID.randomUUID(), expiresAt)
            val otherBefore = findSettlement(otherSettlementId)
            val publishedAt = Instant.parse("2026-11-05T03:08:00.123456Z")
            val afterExpiry = Instant.parse("2026-11-05T04:00:00Z")
            val publishedBefore = settlementRepository.existsActiveOrCompletedSettlement(tripId)

            // when
            settlementIds.forEach { (status, settlementId) ->
                transactionTemplate.execute { settlementRepository.publishSettlement(settlementId, status, publishedAt) }
            }

            // then
            assertSoftly {
                settlementIds.mapValues { (_, id) -> findSettlement(id) } shouldBe
                    tokens.mapValues { (status, token) ->
                        mapOf(
                            "status" to status.name,
                            "settlement_method" to null,
                            "settlement_currency" to null,
                            "preparation_lock_owner_trip_member_id" to ownerTripMemberId,
                            "preparation_lock_token" to token,
                            "preparation_lock_expires_at" to null,
                            "deleted_at" to null,
                            "created_at" to Timestamp.from(publishedAt),
                            "updated_at" to Timestamp.from(publishedAt),
                        )
                    }
                findSettlement(otherSettlementId) shouldBe otherBefore
                publishedBefore shouldBe false
                settlementRepository.existsActiveOrCompletedSettlement(tripId) shouldBe true
                settlementRepository.findExpiredPreparationIds(tripId, afterExpiry) shouldBe listOf(otherSettlementId)
            }
        }

        test("삭제했거나 이미 발행했거나 발행 뒤 취소한 정산을 발행하려 하면 예외를 던지고 정산을 바꾸지 않는다") {
            // given
            val tripId = createTrip()
            val ownerTripMemberId = addGuest(tripId)
            val expiresAt = Instant.parse("2026-11-05T03:15:00Z")
            val settlementIds =
                mapOf(
                    "삭제함" to insertSettlement(tripId, ownerTripMemberId, UUID.randomUUID(), expiresAt, deleted = true),
                    "발행함" to insertSettlement(tripId, ownerTripMemberId, UUID.randomUUID(), expiresAt, status = "IN_PROGRESS"),
                    "정산 완료" to insertSettlement(tripId, ownerTripMemberId, UUID.randomUUID(), expiresAt, status = "COMPLETED"),
                    "발행 뒤 취소" to insertSettlement(tripId, ownerTripMemberId, UUID.randomUUID(), expiresAt, status = "CANCELED"),
                )
            val before = settlementIds.mapValues { (_, id) -> findSettlement(id) }

            // when
            // @Repository의 IllegalStateException은 Spring이 InvalidDataAccessApiUsageException으로 바꿔 전달합니다.
            val causes =
                settlementIds.mapValues { (_, settlementId) ->
                    shouldThrow<InvalidDataAccessApiUsageException> {
                        transactionTemplate.execute {
                            settlementRepository.publishSettlement(
                                settlementId,
                                SettlementStatus.IN_PROGRESS,
                                Instant.parse("2026-11-05T03:08:00Z"),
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

        test("발행 상태로 DRAFT나 CANCELED를 넘기면 예외를 던지고 준비를 바꾸지 않는다") {
            // given
            val tripId = createTrip()
            val ownerTripMemberId = addGuest(tripId)
            val settlementId = insertSettlement(tripId, ownerTripMemberId, UUID.randomUUID(), Instant.parse("2026-11-05T03:15:00Z"))
            val before = findSettlement(settlementId)

            // when
            // @Repository의 IllegalArgumentException은 Spring이 InvalidDataAccessApiUsageException으로 바꿔 전달합니다.
            val causes =
                listOf(SettlementStatus.DRAFT, SettlementStatus.CANCELED).associateWith { status ->
                    shouldThrow<InvalidDataAccessApiUsageException> {
                        transactionTemplate.execute {
                            settlementRepository.publishSettlement(settlementId, status, Instant.parse("2026-11-05T03:08:00Z"))
                        }
                    }.cause is IllegalArgumentException
                }

            // then
            assertSoftly {
                causes shouldBe mapOf(SettlementStatus.DRAFT to true, SettlementStatus.CANCELED to true)
                findSettlement(settlementId) shouldBe before
            }
        }

        test("포함 지출 연결을 저장하면 넘긴 순서와 관계없이 지출마다 한 행을 넘긴 시각으로 기록하고, 같은 정산에 같은 지출을 다시 저장하면 DB 제약으로 거절해 한 행만 남는다") {
            // given
            val tripId = createTrip()
            val ownerTripMemberId = addGuest(tripId)
            val settlementId = insertSettlement(tripId, ownerTripMemberId, UUID.randomUUID(), Instant.parse("2026-11-05T03:15:00Z"))
            val expenseIds = (1..3).map { insertExpense(tripId, ownerTripMemberId) }
            expenseIds.forEach { jdbc.update("UPDATE expense SET settlement_id = ? WHERE id = ?", settlementId, it) }
            val savedAt = Instant.parse("2026-11-05T03:08:00.123456Z")

            // when
            transactionTemplate.execute {
                settlementRepository.saveSettlementExpenses(settlementId, tripId, expenseIds.reversed(), savedAt)
            }
            shouldThrow<DataIntegrityViolationException> {
                transactionTemplate.execute {
                    settlementRepository.saveSettlementExpenses(settlementId, tripId, listOf(expenseIds.first()), savedAt)
                }
            }

            // then
            jdbc.queryForList(
                "SELECT settlement_id, trip_id, expense_id, created_at, updated_at FROM settlement_expense WHERE trip_id = ? ORDER BY id",
                tripId,
            ) shouldBe
                expenseIds.map {
                    mapOf(
                        "settlement_id" to settlementId,
                        "trip_id" to tripId,
                        "expense_id" to it,
                        "created_at" to Timestamp.from(savedAt),
                        "updated_at" to Timestamp.from(savedAt),
                    )
                }
        }

        test("송금 관계를 저장하면 넘긴 순서대로 송금 ID를 반환하고 수령 확인 시각은 비워 두며 생성 시각과 수정 시각을 기록하고, 빈 목록이면 아무것도 저장하지 않는다") {
            // given
            val tripId = createTrip()
            val senderTripMemberId = addGuest(tripId)
            val receiverTripMemberId = addGuest(tripId, "지훈")
            val settlementId = insertSettlement(tripId, receiverTripMemberId, UUID.randomUUID(), Instant.parse("2026-11-05T03:15:00Z"))
            val transfers =
                listOf("KRW" to 6000L, "USD" to 1025L).map { (currency, amount) ->
                    Transfer(
                        settlementId = settlementId,
                        tripId = tripId,
                        senderTripMemberId = senderTripMemberId,
                        receiverTripMemberId = receiverTripMemberId,
                        currency = currency,
                        amount = amount,
                        receivedAt = null,
                    )
                }

            // when
            val noTransferIds = checkNotNull(transactionTemplate.execute { settlementRepository.saveTransfers(emptyList()) })
            val savedWithoutTransfers = jdbc.queryForObject("SELECT count(*) FROM transfer WHERE trip_id = ?", Int::class.java, tripId)
            val transferIds = checkNotNull(transactionTemplate.execute { settlementRepository.saveTransfers(transfers) })

            // then
            assertSoftly {
                noTransferIds shouldBe emptyList()
                savedWithoutTransfers shouldBe 0
                jdbc.queryForList(
                    "SELECT id, settlement_id, trip_id, sender_trip_member_id, receiver_trip_member_id, currency, amount, received_at, " +
                        "created_at IS NOT NULL AND updated_at IS NOT NULL AS audited FROM transfer WHERE trip_id = ? ORDER BY id",
                    tripId,
                ) shouldBe
                    listOf("KRW" to 6000L, "USD" to 1025L).mapIndexed { index, (currency, amount) ->
                        mapOf(
                            "id" to transferIds[index],
                            "settlement_id" to settlementId,
                            "trip_id" to tripId,
                            "sender_trip_member_id" to senderTripMemberId,
                            "receiver_trip_member_id" to receiverTripMemberId,
                            "currency" to currency,
                            "amount" to amount,
                            "received_at" to null,
                            "audited" to true,
                        )
                    }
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

    private fun addGuest(
        tripId: Long,
        tripNickname: String = "서연",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, 'MEMBER', 'GUEST', now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                tripNickname,
            ),
        )

    /** 포함 지출 연결의 외래 키를 채울 원화 12,000원 지출입니다. 결제자와 등록자는 [tripMemberId]입니다. */
    private fun insertExpense(
        tripId: Long,
        tripMemberId: Long,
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
                tripMemberId,
                tripMemberId,
            ),
        )
}
