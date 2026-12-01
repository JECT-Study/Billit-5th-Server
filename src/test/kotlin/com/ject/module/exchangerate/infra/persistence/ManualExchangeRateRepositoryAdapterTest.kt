package com.ject.module.exchangerate.infra.persistence

import com.ject.global.error.BusinessException
import com.ject.module.exchangerate.domain.ExchangeMethod
import com.ject.module.exchangerate.domain.ExchangeRateErrorCode
import com.ject.module.exchangerate.domain.ManualExchangeRate
import com.ject.module.exchangerate.domain.ManualExchangeRateRepository
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class ManualExchangeRateRepositoryAdapterTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var manualExchangeRateRepository: ManualExchangeRateRepository

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM manual_exchange_rate WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id -> jdbc.update("DELETE FROM member WHERE id = ?", id) }
            memberIds.clear()
        }

        test("환율을 소수점 이하 12자리까지 반올림 없이 저장하고 같은 값으로 다시 읽는다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()

            // when
            val saved = manualExchangeRateRepository.save(record(tripId, tripMemberId, rate = "9.12"))

            // then
            assertSoftly {
                jdbc.queryForObject("SELECT rate::text FROM manual_exchange_rate WHERE id = ?", String::class.java, saved.id) shouldBe
                    "9.120000000000"
                manualExchangeRateRepository
                    .findRecords(tripId, tripMemberId, null, null, 0, 20)
                    .single()
                    .rate
                    .compareTo(BigDecimal("9.12")) shouldBe 0
            }
        }

        test("uq_manual_exchange_rate_record 위반은 EXCHANGE_RATE_DUPLICATED로 바꾼다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()
            manualExchangeRateRepository.save(record(tripId, tripMemberId))

            // when
            val exception = shouldThrow<BusinessException> { manualExchangeRateRepository.save(record(tripId, tripMemberId)) }

            // then
            exception.errorCode shouldBe ExchangeRateErrorCode.DUPLICATED
        }

        test("다른 제약 위반은 원래 실패를 유지한다") {
            // given
            val (_, tripMemberId) = createTripWithMember()

            // when
            val exception =
                shouldThrow<DataIntegrityViolationException> { manualExchangeRateRepository.save(record(Long.MAX_VALUE, tripMemberId)) }

            // then
            exception.message?.contains("fk_manual_exchange_rate_trip_id") shouldBe true
        }

        test("기록이 없으면 개인 환율을 저장하고 true를 반환한다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()

            // when
            val saved = saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.50"))

            // then
            assertSoftly {
                saved shouldBe true
                rates(tripId, tripMemberId, "JPY") shouldBe listOf("9.50")
            }
        }

        test("가장 최근 기록과 환율이 같으면 저장하지 않고 false를 반환한다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()
            insertRecord(tripId, tripMemberId, rate = "9.50", date = "2026-11-05", createdAt = "2026-11-05T01:00:00Z")

            // when
            val saved = saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.50", date = "2026-11-06"))

            // then
            assertSoftly {
                saved shouldBe false
                rates(tripId, tripMemberId, "JPY") shouldBe listOf("9.50")
            }
        }

        test("같은 결제 날짜의 기록이 없고 가장 최근 기록과 환율이 같으면 환전 날짜가 달라도 저장하지 않는다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()
            insertRecord(tripId, tripMemberId, rate = "9.50", date = "2026-11-01", createdAt = "2026-11-05T01:00:00Z")

            // when
            val saved =
                saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.50", date = "2026-11-20", method = ExchangeMethod.TRAVEL_CARD))

            // then
            assertSoftly {
                saved shouldBe false
                countRecords(tripId) shouldBe 1
            }
        }

        test("가장 최근 기록이 아닌 기록과 환율이 같아도 가장 최근 기록과 다르면 저장한다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()
            insertRecord(tripId, tripMemberId, rate = "9.50", date = "2026-11-01", createdAt = "2026-11-05T01:00:00Z")
            insertRecord(tripId, tripMemberId, rate = "9.30", date = "2026-11-02", createdAt = "2026-11-05T02:00:00Z")

            // when
            val saved = saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.50", date = "2026-11-03"))

            // then
            assertSoftly {
                saved shouldBe true
                rates(tripId, tripMemberId, "JPY") shouldBe listOf("9.50", "9.30", "9.50")
            }
        }

        test("등록 시각이 같은 기록이 있으면 ID가 큰 기록을 가장 최근 기록으로 본다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()
            insertRecord(tripId, tripMemberId, rate = "9.50", date = "2026-11-01", createdAt = "2026-11-05T01:00:00Z")
            insertRecord(tripId, tripMemberId, rate = "9.30", date = "2026-11-02", createdAt = "2026-11-05T01:00:00Z")

            // when
            val savedSameAsLarger = saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.30", date = "2026-11-03"))
            val savedSameAsSmaller = saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.50", date = "2026-11-04"))

            // then
            assertSoftly {
                savedSameAsLarger shouldBe false
                savedSameAsSmaller shouldBe true
            }
        }

        test("다른 통화나 다른 회원의 기록은 가장 최근 기록으로 보지 않는다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()
            val otherTripMemberId = addTripMember(tripId)
            insertRecord(tripId, tripMemberId, rate = "1380.00", date = "2026-11-05", createdAt = "2026-11-05T01:00:00Z", currency = "USD")
            insertRecord(tripId, otherTripMemberId, rate = "9.50", date = "2026-11-05", createdAt = "2026-11-05T02:00:00Z")

            // when
            val saved = saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.50", date = "2026-11-06"))

            // then
            assertSoftly {
                saved shouldBe true
                rates(tripId, tripMemberId, "JPY") shouldBe listOf("9.50")
            }
        }

        test("같은 결제 날짜의 기록이 있으면 전체 최근 기록이 아니라 그 날짜의 가장 최근 기록과 비교해 환율이 다르면 저장한다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()
            insertRecord(tripId, tripMemberId, rate = "9.50", date = "2026-11-28", createdAt = "2026-11-05T01:00:00Z")
            insertRecord(tripId, tripMemberId, rate = "9.30", date = "2026-11-29", createdAt = "2026-11-05T02:00:00Z")

            // when
            val saved = saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.30", date = "2026-11-28"))

            // then
            assertSoftly {
                saved shouldBe true
                rates(tripId, tripMemberId, "JPY") shouldBe listOf("9.30", "9.30", "9.50")
            }
        }

        test("같은 결제 날짜의 가장 최근 기록과 환전 수단이 달라도 환율이 같으면 저장하지 않는다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()
            insertRecord(tripId, tripMemberId, rate = "9.50", date = "2026-11-28", createdAt = "2026-11-05T01:00:00Z", method = "CASH")

            // when
            val saved =
                saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.50", date = "2026-11-28", method = ExchangeMethod.TRAVEL_CARD))

            // then
            assertSoftly {
                saved shouldBe false
                countRecords(tripId) shouldBe 1
            }
        }

        test("같은 결제 날짜의 가장 최근 기록과 환전 수단이 같아도 환율이 다르면 저장한다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()
            insertRecord(tripId, tripMemberId, rate = "9.50", date = "2026-11-28", createdAt = "2026-11-05T01:00:00Z", method = "CASH")

            // when
            val saved =
                saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.30", date = "2026-11-28", method = ExchangeMethod.TRAVEL_CARD))

            // then
            assertSoftly {
                saved shouldBe true
                countRecords(tripId) shouldBe 2
            }
        }

        test("같은 결제 날짜의 가장 최근 기록과 환율이 같으면 저장하지 않는다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()
            insertRecord(tripId, tripMemberId, rate = "9.50", date = "2026-11-28", createdAt = "2026-11-05T01:00:00Z")
            insertRecord(tripId, tripMemberId, rate = "9.30", date = "2026-11-29", createdAt = "2026-11-05T02:00:00Z")

            // when
            val saved = saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.50", date = "2026-11-28"))

            // then
            assertSoftly {
                saved shouldBe false
                countRecords(tripId) shouldBe 2
            }
        }

        test("같은 날짜, 수단과 환율의 기록이 가장 최근 기록이 아니어도 오류 없이 저장하지 않는다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()
            insertRecord(tripId, tripMemberId, rate = "9.50", date = "2026-11-01", createdAt = "2026-11-05T01:00:00Z")
            insertRecord(tripId, tripMemberId, rate = "9.40", date = "2026-11-01", createdAt = "2026-11-05T02:00:00Z")
            insertRecord(tripId, tripMemberId, rate = "9.30", date = "2026-11-02", createdAt = "2026-11-05T03:00:00Z")

            // when
            val saved = saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.50", date = "2026-11-01"))

            // then
            assertSoftly {
                saved shouldBe false
                countRecords(tripId) shouldBe 3
            }
        }

        test("등록 시각과 수정 시각에 전달한 시각을 저장한다") {
            // given
            val (tripId, tripMemberId) = createTripWithMember()
            val now = Instant.parse("2026-11-05T03:04:05Z")

            // when
            saveIfRateDiffers(record(tripId, tripMemberId, rate = "9.50"), now)

            // then
            val times =
                jdbc.queryForMap(
                    "SELECT created_at, updated_at FROM manual_exchange_rate WHERE trip_id = ?",
                    tripId,
                )
            assertSoftly {
                (times["created_at"] as java.sql.Timestamp).toInstant() shouldBe now
                (times["updated_at"] as java.sql.Timestamp).toInstant() shouldBe now
            }
        }
    }

    private fun saveIfRateDiffers(
        manualExchangeRate: ManualExchangeRate,
        now: Instant = Instant.parse("2026-11-06T00:00:00Z"),
    ): Boolean =
        checkNotNull(
            transactionTemplate.execute { manualExchangeRateRepository.saveIfRateDiffersFromDefault(manualExchangeRate, now) },
        )

    private fun insertRecord(
        tripId: Long,
        tripMemberId: Long,
        rate: String,
        date: String,
        createdAt: String,
        currency: String = "JPY",
        method: String = "CASH",
    ) {
        jdbc.update(
            "INSERT INTO manual_exchange_rate (trip_id, currency, rate, exchange_date, exchange_method, created_by_trip_member_id, " +
                "created_at, updated_at) VALUES (?, ?, ?, ?::date, ?::exchange_method, ?, ?::timestamptz, ?::timestamptz)",
            tripId,
            currency,
            BigDecimal(rate),
            date,
            method,
            tripMemberId,
            createdAt,
            createdAt,
        )
    }

    /** 등록 시각의 역순, 같으면 ID의 역순으로 환율을 소수점 둘째 자리까지 읽습니다. */
    private fun rates(
        tripId: Long,
        tripMemberId: Long,
        currency: String,
    ): List<String> =
        jdbc
            .queryForList(
                "SELECT to_char(rate, 'FM999990.00') FROM manual_exchange_rate " +
                    "WHERE trip_id = ? AND created_by_trip_member_id = ? AND currency = ? ORDER BY created_at DESC, id DESC",
                String::class.java,
                tripId,
                tripMemberId,
                currency,
            ).filterNotNull()

    private fun countRecords(tripId: Long): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM manual_exchange_rate WHERE trip_id = ?", Int::class.java, tripId))

    private fun addTripMember(tripId: Long): Long {
        val memberId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, created_at, updated_at) VALUES ('GOOGLE', 'ACTIVE', now(), now()) RETURNING id",
                    Long::class.java,
                ),
            )
        memberIds.add(memberId)
        return checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, '지훈', 'MEMBER'::trip_member_role, 'MEMBER'::trip_member_status, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                memberId,
            ),
        )
    }

    private fun record(
        tripId: Long,
        tripMemberId: Long,
        rate: String = "9.12",
        date: String = "2026-11-05",
        method: ExchangeMethod = ExchangeMethod.CASH,
    ) = ManualExchangeRate(
        tripId = tripId,
        currency = "JPY",
        rate = BigDecimal(rate),
        exchangeDate = LocalDate.parse(date),
        exchangeMethod = method,
        createdByTripMemberId = tripMemberId,
    )

    /** 여행 ID와 그 여행에 참여한 회원의 여행 참여자 ID를 만듭니다. */
    private fun createTripWithMember(): Pair<Long, Long> {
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
                        "VALUES (?, ?, '민지', 'ADMIN'::trip_member_role, 'MEMBER'::trip_member_status, now(), now()) RETURNING id",
                    Long::class.java,
                    tripId,
                    memberId,
                ),
            )
        return tripId to tripMemberId
    }
}
