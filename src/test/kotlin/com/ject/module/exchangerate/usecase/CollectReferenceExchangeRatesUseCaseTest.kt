package com.ject.module.exchangerate.usecase

import com.ject.module.exchangerate.domain.PublishedExchangeRate
import com.ject.module.exchangerate.domain.ReferenceExchangeRate
import com.ject.module.exchangerate.domain.ReferenceExchangeRateRepository
import com.ject.module.exchangerate.usecase.port.ReferenceRateProviderPort
import com.ject.module.exchangerate.usecase.port.ReferenceRateProviderUnavailableException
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
        val today = LocalDate.parse("2026-11-09")
        val currencies = listOf("JPY", "USD", "EUR", "CNY")

        class FakeRateRepository : ReferenceExchangeRateRepository {
            val rows = mutableListOf<ReferenceExchangeRate>()

            override fun findLatest(
                provider: String,
                currency: String,
                from: LocalDate,
                to: LocalDate,
            ) = rows
                .filter { it.provider == provider && it.currency == currency && !it.baseDate.isBefore(from) && !it.baseDate.isAfter(to) }
                .maxByOrNull { it.baseDate }

            override fun saveIfAbsent(
                provider: String,
                currency: String,
                baseDate: LocalDate,
                rate: BigDecimal,
                createdAt: Instant,
            ): Boolean {
                if (rows.any { it.provider == provider && it.currency == currency && it.baseDate == baseDate }) {
                    return false
                }
                rows.add(ReferenceExchangeRate(provider, currency, baseDate, rate, createdAt))
                return true
            }
        }

        class FakePort(
            private val published: Map<String, PublishedExchangeRate?>,
            private val failures: Map<String, RuntimeException> = emptyMap(),
        ) : ReferenceRateProviderPort {
            val requests = mutableListOf<Pair<String, LocalDate>>()
            override val provider = "ECB"

            override fun fetch(
                currency: String,
                date: LocalDate,
            ): PublishedExchangeRate? {
                requests.add(currency to date)
                failures[currency]?.let { throw it }
                return published[currency]
            }
        }

        fun publishedAll(
            baseDate: String,
            rate: String = "9.0909",
        ) = currencies.associateWith { PublishedExchangeRate(LocalDate.parse(baseDate), BigDecimal(rate)) }

        fun useCase(
            repository: FakeRateRepository,
            port: FakePort,
        ) = CollectReferenceExchangeRatesUseCase(repository, port, clock)

        test("서버 날짜로 통화 4개를 요청하고 고시 기준일의 행으로 저장한다") {
            // given
            val repository = FakeRateRepository()
            val port = FakePort(publishedAll("2026-11-09"))

            // when
            useCase(repository, port).collect()

            // then
            assertSoftly {
                port.requests shouldBe currencies.map { it to today }
                repository.rows.map { it.currency to it.baseDate } shouldBe currencies.map { it to today }
                repository.rows.all { it.provider == "ECB" && it.createdAt == clock.instant() } shouldBe true
            }
        }

        test("고시 기관이 이전 고시값을 주면 서버 날짜가 아니라 반환한 기준일의 행으로 저장한다") {
            // given
            val repository = FakeRateRepository()
            val port = FakePort(publishedAll("2026-11-06", "9.1234"))

            // when
            useCase(repository, port).collect()

            // then
            assertSoftly {
                repository.rows.size shouldBe 4
                repository.rows.all { it.baseDate == LocalDate.parse("2026-11-06") } shouldBe true
                repository.rows.none { it.baseDate == today } shouldBe true
            }
        }

        test("같은 기준일의 행이 있으면 저장하지 않고 기존 행을 바꾸지 않는다") {
            // given
            val repository = FakeRateRepository()
            useCase(repository, FakePort(publishedAll("2026-11-06", "9.1111"))).collect()

            // when
            useCase(repository, FakePort(publishedAll("2026-11-06", "9.2222"))).collect()

            // then
            assertSoftly {
                repository.rows.size shouldBe 4
                repository.rows.all { it.rate.compareTo(BigDecimal("9.1111")) == 0 } shouldBe true
            }
        }

        test("새 기준일의 고시값이 나오면 이전 행을 두고 새 행을 추가한다") {
            // given
            val repository = FakeRateRepository()
            useCase(repository, FakePort(publishedAll("2026-11-06"))).collect()

            // when
            useCase(repository, FakePort(publishedAll("2026-11-09", "9.5"))).collect()

            // then
            repository.rows
                .map { it.baseDate }
                .distinct()
                .sorted() shouldBe listOf(LocalDate.parse("2026-11-06"), today)
        }

        test("고시값이 없는 통화는 저장하지 않고 나머지 통화를 계속 수집한다") {
            // given
            val repository = FakeRateRepository()
            val port = FakePort(publishedAll("2026-11-09") + ("USD" to null))

            // when
            useCase(repository, port).collect()

            // then
            assertSoftly {
                port.requests.size shouldBe 4
                repository.rows.map { it.currency } shouldBe listOf("JPY", "EUR", "CNY")
            }
        }

        test("고시 기관이 장애이면 저장한 통화는 남기고 남은 통화를 요청하지 않는다") {
            // given
            val repository = FakeRateRepository()
            val port =
                FakePort(
                    publishedAll("2026-11-09"),
                    mapOf("USD" to ReferenceRateProviderUnavailableException()),
                )

            // when
            useCase(repository, port).collect()

            // then
            assertSoftly {
                port.requests.map { it.first } shouldBe listOf("JPY", "USD")
                repository.rows.map { it.currency } shouldBe listOf("JPY")
            }
        }

        test("장애로 실패한 다음 실행은 통화 4개를 다시 요청하고 저장하지 않은 통화를 저장한다") {
            // given
            val repository = FakeRateRepository()
            val failing =
                FakePort(
                    publishedAll("2026-11-09"),
                    mapOf("USD" to ReferenceRateProviderUnavailableException()),
                )
            useCase(repository, failing).collect()
            val recovered = FakePort(publishedAll("2026-11-09"))

            // when
            useCase(repository, recovered).collect()

            // then
            assertSoftly {
                recovered.requests.map { it.first } shouldBe currencies
                repository.rows.map { it.currency }.sorted() shouldBe currencies.sorted()
            }
        }
    })
