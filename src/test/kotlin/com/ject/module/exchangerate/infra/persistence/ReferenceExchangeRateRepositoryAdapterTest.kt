package com.ject.module.exchangerate.infra.persistence

import com.ject.module.exchangerate.domain.ReferenceExchangeRateRepository
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class ReferenceExchangeRateRepositoryAdapterTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var referenceExchangeRateRepository: ReferenceExchangeRateRepository

    private val provider = "TEST_ECB"
    private val baseDate = LocalDate.parse("2026-11-06")
    private val createdAt = Instant.parse("2026-11-09T01:00:00Z")

    private fun save(
        currency: String = "JPY",
        date: LocalDate = baseDate,
        rate: String = "9.11",
    ) = referenceExchangeRateRepository.saveIfAbsent(provider, currency, date, BigDecimal(rate), createdAt)

    private fun rowCount() =
        jdbc.queryForObject("SELECT count(*) FROM reference_exchange_rate WHERE provider = ?", Long::class.java, provider)

    init {
        afterEach {
            jdbc.update("DELETE FROM reference_exchange_rate WHERE provider = ?", provider)
        }

        test("행을 저장하면 반올림하지 않은 환율과 기준일을 다시 읽을 수 있다") {
            // given
            val rate = BigDecimal("9.090912345678")

            // when
            val saved = referenceExchangeRateRepository.saveIfAbsent(provider, "JPY", baseDate, rate, createdAt)

            // then
            val found = referenceExchangeRateRepository.findLatest(provider, "JPY", baseDate, baseDate)
            assertSoftly {
                saved shouldBe true
                found?.rate?.compareTo(rate) shouldBe 0
                found?.baseDate shouldBe baseDate
                found?.createdAt shouldBe createdAt
                jdbc.queryForObject(
                    "SELECT rate::text FROM reference_exchange_rate WHERE provider = ?",
                    String::class.java,
                    provider,
                ) shouldBe
                    "9.090912345678"
            }
        }

        test("같은 고시 기관, 통화와 기준일의 행이 있으면 저장하지 않고 기존 행을 바꾸지 않는다") {
            // given
            save(rate = "9.1111")

            // when
            val saved = save(rate = "9.2222")

            // then
            val found = referenceExchangeRateRepository.findLatest(provider, "JPY", baseDate, baseDate)
            assertSoftly {
                saved shouldBe false
                found?.rate?.compareTo(BigDecimal("9.1111")) shouldBe 0
                rowCount() shouldBe 1L
            }
        }

        test("통화나 기준일이 다르면 별개 행으로 저장한다") {
            // when
            val jpy = save("JPY")
            val usd = save("USD", rate = "1358.73")
            val nextDay = save("JPY", baseDate.plusDays(1))

            // then
            assertSoftly {
                jpy shouldBe true
                usd shouldBe true
                nextDay shouldBe true
                rowCount() shouldBe 3L
            }
        }

        test("같은 행을 동시에 저장해도 한 행만 저장하고 모든 요청이 오류 없이 끝난다") {
            // given
            val threads = 8
            val executor = Executors.newFixedThreadPool(threads)
            val ready = CountDownLatch(threads)
            val start = CountDownLatch(1)

            // when
            val futures =
                (1..threads).map { index ->
                    executor.submit<Boolean> {
                        ready.countDown()
                        start.await()
                        save(rate = "9.$index")
                    }
                }
            ready.await()
            start.countDown()
            val results = futures.map { it.get() }
            executor.shutdown()

            // then
            assertSoftly {
                results.count { it } shouldBe 1
                rowCount() shouldBe 1L
            }
        }

        test("기간 안의 행 중 기준일이 가장 늦은 행을 반환한다") {
            // given
            save(date = baseDate.minusDays(3), rate = "9.01")
            save(date = baseDate, rate = "9.02")
            save(date = baseDate.plusDays(2), rate = "9.03")

            // when
            val found = referenceExchangeRateRepository.findLatest(provider, "JPY", baseDate.minusDays(7), baseDate.plusDays(1))

            // then
            assertSoftly {
                found?.baseDate shouldBe baseDate
                found?.rate?.compareTo(BigDecimal("9.02")) shouldBe 0
            }
        }

        test("기간의 시작일과 종료일에 있는 행도 반환한다") {
            // given
            save("JPY", baseDate.minusDays(7))
            save("USD", baseDate)

            // when
            val onFrom = referenceExchangeRateRepository.findLatest(provider, "JPY", baseDate.minusDays(7), baseDate)
            val onTo = referenceExchangeRateRepository.findLatest(provider, "USD", baseDate.minusDays(7), baseDate)

            // then
            assertSoftly {
                onFrom?.baseDate shouldBe baseDate.minusDays(7)
                onTo?.baseDate shouldBe baseDate
            }
        }

        test("기간 밖의 행이나 다른 통화, 다른 고시 기관의 행만 있으면 null을 반환한다") {
            // given
            save("JPY", baseDate.minusDays(8))
            save("JPY", baseDate.plusDays(1))
            save("USD", baseDate)
            jdbc.update(
                "INSERT INTO reference_exchange_rate (provider, currency, base_date, rate, created_at) VALUES (?, 'JPY', ?, 9.11, ?::timestamptz)",
                "OTHER_$provider",
                baseDate,
                createdAt.toString(),
            )

            // when
            val found = referenceExchangeRateRepository.findLatest(provider, "JPY", baseDate.minusDays(7), baseDate)

            // then
            found shouldBe null
            jdbc.update("DELETE FROM reference_exchange_rate WHERE provider = ?", "OTHER_$provider")
        }
    }
}
