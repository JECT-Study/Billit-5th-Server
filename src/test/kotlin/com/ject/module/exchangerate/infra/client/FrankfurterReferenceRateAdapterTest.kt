package com.ject.module.exchangerate.infra.client

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.ject.external.exchangerate.ExchangeRateClient
import com.ject.external.exchangerate.ExchangeRateData
import com.ject.external.exchangerate.ExchangeRateException
import com.ject.external.exchangerate.ExchangeRateFailureReason
import com.ject.external.exchangerate.frankfurter.FrankfurterProperties
import com.ject.module.exchangerate.usecase.port.ReferenceRateProviderUnavailableException
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate

class FrankfurterReferenceRateAdapterTest :
    FunSpec({
        val date = LocalDate.parse("2026-11-07")

        fun adapter(
            client: ExchangeRateClient,
            meterRegistry: SimpleMeterRegistry = SimpleMeterRegistry(),
        ) = FrankfurterReferenceRateAdapter(
            client,
            FrankfurterProperties("ECB", "https://api.frankfurter.dev", Duration.ofSeconds(1), Duration.ofSeconds(2)),
            meterRegistry,
        )

        test("결제 통화를 기준 통화로, KRW를 대상 통화로 조회해 실제 기준일과 환율을 반환한다") {
            // given
            var requested: Triple<String, Set<String>, LocalDate>? = null
            val client =
                object : ExchangeRateClient {
                    override fun fetch(
                        base: String,
                        quotes: Set<String>,
                        date: LocalDate,
                    ): List<ExchangeRateData> {
                        requested = Triple(base, quotes, date)
                        return listOf(ExchangeRateData(LocalDate.parse("2026-11-06"), base, "KRW", BigDecimal("8.5819"), "ECB"))
                    }
                }

            // when
            val result = adapter(client).fetch("JPY", date)

            // then
            assertSoftly {
                requested shouldBe Triple("JPY", setOf("KRW"), date)
                result?.baseDate shouldBe LocalDate.parse("2026-11-06")
                result?.rate shouldBe BigDecimal("8.5819")
            }
        }

        test("고시 기관이 빈 목록을 주면 고시값 없음으로 반환한다") {
            // given
            val client =
                object : ExchangeRateClient {
                    override fun fetch(
                        base: String,
                        quotes: Set<String>,
                        date: LocalDate,
                    ): List<ExchangeRateData> = emptyList()
                }

            // when
            val result = adapter(client).fetch("JPY", date)

            // then
            result.shouldBeNull()
        }

        ExchangeRateFailureReason.entries.forEach { reason ->
            test("외부 조회가 $reason 로 실패하면 고시값 없음이 아니라 조회 불가 예외로 바꾸고 원인을 보존한다") {
                // given
                val client =
                    object : ExchangeRateClient {
                        override fun fetch(
                            base: String,
                            quotes: Set<String>,
                            date: LocalDate,
                        ): List<ExchangeRateData> = throw ExchangeRateException(reason)
                    }

                // when
                val exception = shouldThrow<ReferenceRateProviderUnavailableException> { adapter(client).fetch("JPY", date) }

                // then
                (exception.cause as ExchangeRateException).reason shouldBe reason
            }
        }

        test("제공자 코드는 설정한 환율 제공 기관이다") {
            // given
            val client =
                object : ExchangeRateClient {
                    override fun fetch(
                        base: String,
                        quotes: Set<String>,
                        date: LocalDate,
                    ): List<ExchangeRateData> = emptyList()
                }

            // when
            val provider = adapter(client).provider

            // then
            provider shouldBe "ECB"
        }

        test("외부 조회가 성공하면 호출 시간을 SUCCESS 결과로 기록한다") {
            // given
            val meterRegistry = SimpleMeterRegistry()
            val client =
                object : ExchangeRateClient {
                    override fun fetch(
                        base: String,
                        quotes: Set<String>,
                        date: LocalDate,
                    ): List<ExchangeRateData> = emptyList()
                }

            // when
            adapter(client, meterRegistry).fetch("JPY", date)

            // then
            val timer =
                meterRegistry
                    .get(
                        "exchange.rate.provider.fetch",
                    ).tags("provider", "ECB", "result", "SUCCESS")
                    .timer()
            timer.count() shouldBe 1
        }

        listOf(ExchangeRateFailureReason.CONNECT_TIMEOUT, ExchangeRateFailureReason.READ_TIMEOUT).forEach { reason ->
            test("외부 조회가 $reason 로 실패하면 로그의 reason과 지표의 result에 같은 이름을 남긴다") {
                // given
                val meterRegistry = SimpleMeterRegistry()
                val client =
                    object : ExchangeRateClient {
                        override fun fetch(
                            base: String,
                            quotes: Set<String>,
                            date: LocalDate,
                        ): List<ExchangeRateData> = throw ExchangeRateException(reason)
                    }
                val logger = LoggerFactory.getLogger(FrankfurterReferenceRateAdapter::class.java) as Logger
                val appender = ListAppender<ILoggingEvent>().apply { start() }
                logger.addAppender(appender)

                // when
                try {
                    shouldThrow<ReferenceRateProviderUnavailableException> { adapter(client, meterRegistry).fetch("JPY", date) }
                } finally {
                    logger.detachAppender(appender)
                }

                // then
                val timer = meterRegistry.get("exchange.rate.provider.fetch").tags("result", reason.name).timer()
                assertSoftly {
                    timer.count() shouldBe 1
                    appender.list.single().formattedMessage shouldStartWith
                        "event=exchange_rate_unavailable provider=ECB reason=${reason.name} "
                    meterRegistry
                        .find("exchange.rate.provider.fetch")
                        .tags("result", "SUCCESS")
                        .timer()
                        .shouldBeNull()
                }
            }
        }
    })
