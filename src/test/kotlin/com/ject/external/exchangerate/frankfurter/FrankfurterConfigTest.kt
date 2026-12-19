package com.ject.external.exchangerate.frankfurter

import com.ject.external.exchangerate.ExchangeRateException
import com.ject.external.exchangerate.ExchangeRateFailureReason
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.micrometer.observation.ObservationRegistry
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.ConfigurationPropertySources
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.io.ClassPathResource
import java.math.BigDecimal
import java.net.InetSocketAddress
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.Executors

class FrankfurterConfigTest :
    FunSpec({
        // 서버 날짜(Asia/Seoul)는 2026-12-19입니다.
        val clock = Clock.fixed(Instant.parse("2026-12-19T00:00:00Z"), ZoneOffset.UTC)
        val date = LocalDate.parse("2026-12-19")
        val body = """[{"date":"2026-12-18","base":"JPY","quote":"KRW","rate":9.0909}]"""
        lateinit var server: HttpServer

        // 응답을 늦추는 요청이 다음 요청을 막지 않도록 요청마다 스레드를 씁니다.
        fun startServer(delay: Duration): String {
            server =
                HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                    createContext("/") { exchange ->
                        Thread.sleep(delay.toMillis())
                        val bytes = body.toByteArray()
                        exchange.responseHeaders.add("Content-Type", "application/json")
                        exchange.sendResponseHeaders(200, bytes.size.toLong())
                        exchange.responseBody.use { it.write(bytes) }
                    }
                    executor = Executors.newCachedThreadPool()
                    start()
                }
            return "http://127.0.0.1:${server.address.port}"
        }

        // application-test.yml의 app.exchange-rate.frankfurter 값을 읽습니다.
        fun configuredTimeout(key: String): Duration {
            val sources = YamlPropertySourceLoader().load("application-test", ClassPathResource("application-test.yml"))
            return Binder(ConfigurationPropertySources.from(sources))
                .bind("app.exchange-rate.frankfurter.$key", Duration::class.java)
                .get()
        }

        afterTest { server.stop(0) }

        test("응답이 2초를 넘어도 설정 파일의 응답 대기 시간 안에 오면 환율을 받는다") {
            // given
            val baseUrl = startServer(delay = Duration.ofMillis(2_500))
            val properties =
                FrankfurterProperties("ECB", baseUrl, configuredTimeout("connect-timeout"), configuredTimeout("read-timeout"))
            val client = FrankfurterConfig().exchangeRateClient(properties, clock, ObservationRegistry.NOOP)

            // when
            val rates = client.fetch("JPY", setOf("KRW"), date)

            // then
            assertSoftly {
                rates.size shouldBe 1
                rates.single().date shouldBe LocalDate.parse("2026-12-18")
                rates.single().rate shouldBe BigDecimal("9.0909")
            }
        }

        test("응답이 설정한 응답 대기 시간을 넘기면 TIMEOUT으로 실패한다") {
            // given
            val baseUrl = startServer(delay = Duration.ofSeconds(2))
            val properties = FrankfurterProperties("ECB", baseUrl, configuredTimeout("connect-timeout"), Duration.ofMillis(300))
            val client = FrankfurterConfig().exchangeRateClient(properties, clock, ObservationRegistry.NOOP)

            // when
            val failure = shouldThrow<ExchangeRateException> { client.fetch("JPY", setOf("KRW"), date) }

            // then
            failure.reason shouldBe ExchangeRateFailureReason.TIMEOUT
        }
    })
