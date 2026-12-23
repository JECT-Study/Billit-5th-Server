package com.ject.module.exchangerate.usecase

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.exchangerate.domain.ExchangeRateErrorCode
import com.ject.module.exchangerate.domain.PublishedExchangeRate
import com.ject.module.exchangerate.domain.ReferenceExchangeRate
import com.ject.module.exchangerate.domain.ReferenceExchangeRateRepository
import com.ject.module.exchangerate.usecase.port.ReferenceRateProviderPort
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class GetReferenceExchangeRateUseCaseTest :
    FunSpec({
        // 서버 날짜(Asia/Seoul)는 2026-11-09(월)입니다. UTC 2026-11-08T15:30은 서울 2026-11-09 00:30입니다.
        val now = Instant.parse("2026-11-08T15:30:00Z")
        val today = LocalDate.parse("2026-11-09")

        class FakeRepository : ReferenceExchangeRateRepository {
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

        class FakePort : ReferenceRateProviderPort {
            var calls = 0
            override val provider = "ECB"

            override fun fetch(
                currency: String,
                date: LocalDate,
            ): PublishedExchangeRate? {
                calls++
                return null
            }
        }

        fun useCase(
            repository: FakeRepository,
            port: FakePort,
            clock: Clock = Clock.fixed(now, ZoneOffset.UTC),
            meterRegistry: SimpleMeterRegistry = SimpleMeterRegistry(),
        ) = GetReferenceExchangeRateUseCase(repository, port, clock, meterRegistry)

        fun FakeRepository.save(
            baseDate: String,
            rate: String = "9.0909",
            currency: String = "JPY",
        ) = saveIfAbsent("ECB", currency, LocalDate.parse(baseDate), BigDecimal(rate), now)

        test("결제일과 같은 기준일의 행을 고시 기관을 호출하지 않고 반환한다") {
            // given
            val repository = FakeRepository().also { it.save("2026-11-07", "9.126") }
            val port = FakePort()

            // when
            val result = useCase(repository, port).get("JPY", LocalDate.parse("2026-11-07"))

            // then
            assertSoftly {
                port.calls shouldBe 0
                result.rate shouldBe BigDecimal("9.13")
                result.baseDate shouldBe LocalDate.parse("2026-11-07")
                result.provider shouldBe "ECB"
            }
        }

        test("결제일에 행이 없으면 결제일보다 늦지 않은 기준일 중 가장 늦은 행을 반환한다") {
            // given
            val repository =
                FakeRepository().also {
                    it.save("2026-11-03", "9.0000")
                    it.save("2026-11-06", "9.1111")
                    it.save("2026-11-09", "9.9999")
                }

            // when
            val result = useCase(repository, FakePort()).get("JPY", LocalDate.parse("2026-11-08"))

            // then
            assertSoftly {
                result.baseDate shouldBe LocalDate.parse("2026-11-06")
                result.rate shouldBe BigDecimal("9.11")
            }
        }

        test("다른 통화의 행은 반환하지 않는다") {
            // given
            val repository = FakeRepository().also { it.save("2026-11-07", currency = "USD") }

            // when
            val exception = shouldThrow<BusinessException> { useCase(repository, FakePort()).get("JPY", LocalDate.parse("2026-11-07")) }

            // then
            exception.errorCode shouldBe ExchangeRateErrorCode.NOT_PUBLISHED
        }

        test("기준일이 결제일보다 7일 이전이면 환율을 반환한다") {
            // given
            val repository = FakeRepository().also { it.save("2026-10-31") }

            // when
            val result = useCase(repository, FakePort()).get("JPY", LocalDate.parse("2026-11-07"))

            // then
            result.baseDate shouldBe LocalDate.parse("2026-10-31")
        }

        test("기준일이 결제일보다 8일 이전이면 404를 반환한다") {
            // given
            val repository = FakeRepository().also { it.save("2026-10-30") }

            // when
            val exception = shouldThrow<BusinessException> { useCase(repository, FakePort()).get("JPY", LocalDate.parse("2026-11-07")) }

            // then
            exception.errorCode shouldBe ExchangeRateErrorCode.NOT_PUBLISHED
        }

        test("결제일보다 늦은 기준일의 행만 있으면 404를 반환한다") {
            // given
            val repository = FakeRepository().also { it.save("2026-11-08") }

            // when
            val exception = shouldThrow<BusinessException> { useCase(repository, FakePort()).get("JPY", LocalDate.parse("2026-11-07")) }

            // then
            exception.errorCode shouldBe ExchangeRateErrorCode.NOT_PUBLISHED
        }

        test("행이 없어도 고시 기관을 호출하지 않는다") {
            // given
            val port = FakePort()

            // when
            shouldThrow<BusinessException> { useCase(FakeRepository(), port).get("JPY", LocalDate.parse("2026-11-07")) }

            // then
            port.calls shouldBe 0
        }

        test("응답의 환율은 소수점 셋째 자리에서 HALF_UP으로 반올림한다") {
            // given
            val repository = FakeRepository().also { it.save("2026-11-06", "9.125") }

            // when
            val result = useCase(repository, FakePort()).get("JPY", LocalDate.parse("2026-11-06"))

            // then
            result.rate shouldBe BigDecimal("9.13")
        }

        test("저장한 행을 찾으면 조회 지표에 hit를 기록한다") {
            // given
            val meterRegistry = SimpleMeterRegistry()
            val repository = FakeRepository().also { it.save("2026-11-06", "9.126") }

            // when
            useCase(repository, FakePort(), meterRegistry = meterRegistry).get("JPY", LocalDate.parse("2026-11-07"))

            // then
            assertSoftly {
                meterRegistry
                    .get("exchange.rate.reference.lookup")
                    .tags("result", "hit")
                    .counter()
                    .count() shouldBe 1.0
                meterRegistry.find("exchange.rate.reference.lookup").tags("result", "miss").counter() shouldBe null
            }
        }

        test("저장한 행을 찾지 못하면 조회 지표에 miss를 기록한다") {
            // given
            val meterRegistry = SimpleMeterRegistry()

            // when
            shouldThrow<BusinessException> {
                useCase(FakeRepository(), FakePort(), meterRegistry = meterRegistry).get("JPY", LocalDate.parse("2026-11-07"))
            }

            // then
            meterRegistry
                .get("exchange.rate.reference.lookup")
                .tags("result", "miss")
                .counter()
                .count() shouldBe 1.0
        }

        test("저장한 행을 찾지 못했을 때만 통화와 결제일을 로그로 남긴다") {
            // given
            val repository = FakeRepository().also { it.save("2026-11-06") }
            val logger = LoggerFactory.getLogger(GetReferenceExchangeRateUseCase::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)

            // when
            try {
                useCase(repository, FakePort()).get("JPY", LocalDate.parse("2026-11-07"))
                shouldThrow<BusinessException> { useCase(repository, FakePort()).get("JPY", LocalDate.parse("2026-06-01")) }
            } finally {
                logger.detachAppender(appender)
                appender.stop()
            }

            // then
            appender.list.map { it.formattedMessage } shouldBe
                listOf("event=reference_rate_not_found provider=ECB currency=JPY paidDate=2026-06-01")
        }

        test("서버 날짜의 다음 날인 결제일은 400으로 거절한다") {
            // given
            val repository = FakeRepository().also { it.save("2026-11-09") }

            // when
            val exception = shouldThrow<BusinessException> { useCase(repository, FakePort()).get("JPY", today.plusDays(1)) }

            // then
            exception.errorCode shouldBe CommonErrorCode.INVALID_REQUEST
        }

        test("서버 날짜(Asia/Seoul)와 같은 결제일은 UTC로는 전날이어도 거절하지 않는다") {
            // given
            val repository = FakeRepository().also { it.save("2026-11-06") }

            // when
            val result = useCase(repository, FakePort()).get("JPY", today)

            // then
            result.baseDate shouldBe LocalDate.parse("2026-11-06")
        }

        // UTC 2026-11-08T10:30은 서울 2026-11-08 19:30이고 UTC+14 2026-11-09 00:30입니다.
        val beforeSeoulMidnight = Clock.fixed(Instant.parse("2026-11-08T10:30:00Z"), ZoneOffset.UTC)

        test("서울 날짜로는 다음 날이어도 UTC+14의 현재 날짜와 같은 결제일은 환율을 조회한다") {
            // given
            val repository = FakeRepository().also { it.save("2026-11-06") }

            // when
            val result = useCase(repository, FakePort(), beforeSeoulMidnight).get("JPY", LocalDate.parse("2026-11-09"))

            // then
            result.baseDate shouldBe LocalDate.parse("2026-11-06")
        }

        test("UTC+14의 현재 날짜 다음 날인 결제일은 400으로 거절한다") {
            // given
            val repository = FakeRepository().also { it.save("2026-11-06") }

            // when
            val exception =
                shouldThrow<BusinessException> {
                    useCase(repository, FakePort(), beforeSeoulMidnight).get("JPY", LocalDate.parse("2026-11-10"))
                }

            // then
            exception.errorCode shouldBe CommonErrorCode.INVALID_REQUEST
        }
    })
