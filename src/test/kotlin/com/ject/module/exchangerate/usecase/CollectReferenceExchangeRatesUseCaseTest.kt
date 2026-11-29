package com.ject.module.exchangerate.usecase

import com.ject.global.error.BusinessException
import com.ject.module.exchangerate.domain.ExchangeRateErrorCode
import com.ject.module.exchangerate.domain.PublishedExchangeRate
import com.ject.module.exchangerate.domain.ReferenceExchangeRate
import com.ject.module.exchangerate.domain.ReferenceExchangeRateCollectionRepository
import com.ject.module.exchangerate.domain.ReferenceExchangeRateRepository
import com.ject.module.exchangerate.usecase.port.ReferenceRateProviderPort
import io.kotest.assertions.assertSoftly
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class CollectReferenceExchangeRatesUseCaseTest :
    FunSpec({
        // 서버 날짜(Asia/Seoul)는 2026-11-09(월)입니다. UTC 2026-11-08T18:00은 서울 2026-11-09 03:00입니다.
        val clock = Clock.fixed(Instant.parse("2026-11-08T18:00:00Z"), ZoneOffset.UTC)
        val firstDate = LocalDate.parse("2026-10-26")
        val yesterday = LocalDate.parse("2026-11-08")

        class FakeRateRepository : ReferenceExchangeRateRepository {
            val rows = mutableListOf<ReferenceExchangeRate>()

            override fun find(
                provider: String,
                currency: String,
                rateDate: LocalDate,
            ) = rows.firstOrNull { it.provider == provider && it.currency == currency && it.rateDate == rateDate }

            override fun saveIfAbsent(
                provider: String,
                currency: String,
                rateDate: LocalDate,
                baseDate: LocalDate,
                rate: BigDecimal,
                createdAt: Instant,
            ): Boolean {
                if (find(provider, currency, rateDate) != null) {
                    return false
                }
                rows.add(ReferenceExchangeRate(provider, currency, rateDate, baseDate, rate, createdAt))
                return true
            }
        }

        class FakeCollectionRepository(
            val completed: MutableSet<LocalDate> = mutableSetOf(),
            private val leaseDeniedDates: Set<LocalDate> = emptySet(),
        ) : ReferenceExchangeRateCollectionRepository {
            val acquired = mutableListOf<LocalDate>()

            override fun findCompletedRateDates(
                provider: String,
                from: LocalDate,
                to: LocalDate,
            ) = completed.filter { it in from..to }.toSet()

            override fun acquireLease(
                provider: String,
                rateDate: LocalDate,
                leaseExpiresAt: Instant,
                now: Instant,
            ): Boolean {
                if (rateDate in leaseDeniedDates) {
                    return false
                }
                acquired.add(rateDate)
                return true
            }

            override fun complete(
                provider: String,
                rateDate: LocalDate,
                now: Instant,
            ) = completed.add(rateDate)
        }

        class FakePort(
            private val response: (String, LocalDate) -> PublishedExchangeRate?,
        ) : ReferenceRateProviderPort {
            val calls = mutableListOf<Pair<String, LocalDate>>()
            override val provider = "ECB"

            override fun fetch(
                currency: String,
                date: LocalDate,
            ): PublishedExchangeRate? {
                calls.add(currency to date)
                return response(currency, date)
            }
        }

        fun published(
            baseDate: LocalDate,
            rate: String = "9.0909",
        ) = PublishedExchangeRate(baseDate, BigDecimal(rate))

        fun useCase(
            rates: FakeRateRepository,
            collections: FakeCollectionRepository,
            port: FakePort,
        ) = CollectReferenceExchangeRatesUseCase(rates, collections, port, clock)

        test("고시일이 날짜와 같으면 지원 통화 4개의 행을 저장하고 수집 대상 14일을 모두 완료로 기록한다") {
            // given
            val rates = FakeRateRepository()
            val collections = FakeCollectionRepository()
            val port = FakePort { _, date -> published(date) }

            // when
            useCase(rates, collections, port).collect()

            // then
            assertSoftly {
                collections.completed shouldBe (0L until 14L).map { firstDate.plusDays(it) }.toSet()
                rates.rows.size shouldBe 56
                rates.rows.map { it.currency }.toSet() shouldBe setOf("JPY", "USD", "EUR", "CNY")
            }
        }

        test("수집을 마친 날짜는 실행권을 얻지 않고 고시 기관을 호출하지 않는다") {
            // given
            val collections = FakeCollectionRepository((0L until 14L).map { firstDate.plusDays(it) }.toMutableSet())
            val port = FakePort { _, date -> published(date) }

            // when
            useCase(FakeRateRepository(), collections, port).collect()

            // then
            assertSoftly {
                collections.acquired shouldBe emptyList()
                port.calls shouldBe emptyList()
            }
        }

        test("고시가 없는 날짜가 서버 날짜보다 2일 이상 이전이면 이전 고시값으로 저장하고 완료로 기록한다") {
            // given
            val saturday = LocalDate.parse("2026-11-07")
            val friday = LocalDate.parse("2026-11-06")
            val collections = FakeCollectionRepository(((0L until 14L).map { firstDate.plusDays(it) } - saturday).toMutableSet())
            val rates = FakeRateRepository()
            val port = FakePort { _, _ -> published(friday) }

            // when
            useCase(rates, collections, port).collect()

            // then
            assertSoftly {
                rates.rows.map { it.rateDate to it.baseDate }.toSet() shouldBe setOf(saturday to friday)
                rates.rows.size shouldBe 4
                collections.completed.contains(saturday) shouldBe true
            }
        }

        test("고시가 없는 날짜가 서버 날짜보다 1일 이전이면 행을 저장하지 않고 완료로 기록하지 않는다") {
            // given
            val collections = FakeCollectionRepository((0L until 13L).map { firstDate.plusDays(it) }.toMutableSet())
            val rates = FakeRateRepository()
            val port = FakePort { _, _ -> published(LocalDate.parse("2026-11-06")) }

            // when
            useCase(rates, collections, port).collect()

            // then
            assertSoftly {
                rates.rows shouldBe emptyList()
                collections.completed.contains(yesterday) shouldBe false
            }
        }

        test("고시값이 없는 날짜는 완료로 기록하지 않고 다음 날짜를 계속 수집한다") {
            // given
            val collections = FakeCollectionRepository()
            val rates = FakeRateRepository()
            val port = FakePort { _, date -> if (date == firstDate) null else published(date) }

            // when
            useCase(rates, collections, port).collect()

            // then
            assertSoftly {
                collections.completed.contains(firstDate) shouldBe false
                collections.completed.size shouldBe 13
                rates.rows.size shouldBe 52
            }
        }

        test("고시 기관이 장애이면 저장한 통화는 남기고 완료를 기록하지 않으며 남은 날짜를 수집하지 않는다") {
            // given
            val collections = FakeCollectionRepository()
            val rates = FakeRateRepository()
            val port =
                FakePort { currency, date ->
                    if (currency == "EUR") throw BusinessException(ExchangeRateErrorCode.PROVIDER_UNAVAILABLE)
                    published(date)
                }

            // when
            useCase(rates, collections, port).collect()

            // then
            assertSoftly {
                rates.rows.map { it.currency } shouldBe listOf("JPY", "USD")
                collections.completed shouldBe emptySet()
                port.calls.map { it.second }.toSet() shouldBe setOf(firstDate)
            }
        }

        test("이미 저장한 통화는 고시 기관에 요청하지 않고 나머지 통화만 요청한다") {
            // given
            val collections = FakeCollectionRepository((1L until 14L).map { firstDate.plusDays(it) }.toMutableSet())
            val rates = FakeRateRepository()
            rates.saveIfAbsent("ECB", "JPY", firstDate, firstDate, BigDecimal("9.0000"), Instant.EPOCH)
            rates.saveIfAbsent("ECB", "USD", firstDate, firstDate, BigDecimal("1380.0000"), Instant.EPOCH)
            val port = FakePort { _, date -> published(date) }

            // when
            useCase(rates, collections, port).collect()

            // then
            assertSoftly {
                port.calls.map { it.first } shouldBe listOf("EUR", "CNY")
                collections.completed.contains(firstDate) shouldBe true
            }
        }

        test("다른 실행이 실행권을 가진 날짜는 건너뛰고 나머지 날짜를 수집한다") {
            // given
            val collections = FakeCollectionRepository(leaseDeniedDates = setOf(firstDate))
            val port = FakePort { _, date -> published(date) }

            // when
            useCase(FakeRateRepository(), collections, port).collect()

            // then
            assertSoftly {
                port.calls.none { it.second == firstDate } shouldBe true
                collections.completed.size shouldBe 13
            }
        }
    })
