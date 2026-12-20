package com.ject.external.exchangerate.frankfurter

import com.ject.external.exchangerate.ExchangeRateException
import com.ject.external.exchangerate.ExchangeRateFailureReason
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.micrometer.observation.ObservationRegistry
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.ConfigurationPropertySources
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.io.ClassPathResource
import java.math.BigDecimal
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class FrankfurterConfigTest :
    FunSpec({
        // 서버 날짜(Asia/Seoul)는 2026-12-19입니다.
        val clock = Clock.fixed(Instant.parse("2026-12-19T00:00:00Z"), ZoneOffset.UTC)
        val date = LocalDate.parse("2026-12-19")
        val body = """[{"date":"2026-12-18","base":"JPY","quote":"KRW","rate":9.0909}]"""
        val cleanups = mutableListOf<() -> Unit>()

        // 응답을 늦추는 요청이 다음 요청을 막지 않도록 요청마다 스레드를 씁니다.
        fun startServer(delay: Duration): String {
            val server =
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
            cleanups += { server.stop(0) }
            return "http://127.0.0.1:${server.address.port}"
        }

        // TCP 연결은 받지만 TLS 응답을 보내지 않아 HTTPS 연결 준비가 끝나지 않는 서버입니다. 연결을 계속 붙잡습니다.
        fun startSilentHttpsServer(): String {
            val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
            val accepted = CopyOnWriteArrayList<Socket>()
            thread(isDaemon = true) {
                try {
                    while (true) {
                        accepted += server.accept()
                    }
                } catch (_: SocketException) {
                    // 서버를 닫으면 accept가 끝납니다.
                }
            }
            cleanups += {
                server.close()
                accepted.forEach { runCatching { it.close() } }
            }
            return "https://127.0.0.1:${server.localPort}"
        }

        // application-test.yml의 app.exchange-rate.frankfurter 값을 읽습니다.
        fun configuredTimeout(key: String): Duration {
            val sources = YamlPropertySourceLoader().load("application-test", ClassPathResource("application-test.yml"))
            return Binder(ConfigurationPropertySources.from(sources))
                .bind("app.exchange-rate.frankfurter.$key", Duration::class.java)
                .get()
        }

        afterTest {
            cleanups.forEach { it() }
            cleanups.clear()
        }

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

        test("응답이 설정한 응답 대기 시간을 넘기면 READ_TIMEOUT으로 실패한다") {
            // given
            val baseUrl = startServer(delay = Duration.ofSeconds(2))
            val properties = FrankfurterProperties("ECB", baseUrl, configuredTimeout("connect-timeout"), Duration.ofMillis(300))
            val client = FrankfurterConfig().exchangeRateClient(properties, clock, ObservationRegistry.NOOP)

            // when
            val failure = shouldThrow<ExchangeRateException> { client.fetch("JPY", setOf("KRW"), date) }

            // then
            failure.reason shouldBe ExchangeRateFailureReason.READ_TIMEOUT
        }

        test("연결 준비가 설정한 연결 대기 시간 안에 끝나지 않으면 응답 대기 시간을 기다리지 않고 CONNECT_TIMEOUT으로 실패한다") {
            // given
            val baseUrl = startSilentHttpsServer()
            val properties = FrankfurterProperties("ECB", baseUrl, Duration.ofMillis(300), configuredTimeout("read-timeout"))
            val client = FrankfurterConfig().exchangeRateClient(properties, clock, ObservationRegistry.NOOP)

            // when
            val startedAt = System.nanoTime()
            val failure = shouldThrow<ExchangeRateException> { client.fetch("JPY", setOf("KRW"), date) }
            val elapsed = Duration.ofNanos(System.nanoTime() - startedAt)

            // then
            assertSoftly {
                failure.reason shouldBe ExchangeRateFailureReason.CONNECT_TIMEOUT
                elapsed shouldBeLessThan Duration.ofSeconds(5)
            }
        }

        test("연결 준비 시간도 응답 대기 시간에 포함해 세므로 연결 대기 시간 전에 응답 대기 시간이 지나면 READ_TIMEOUT으로 실패한다") {
            // given
            val baseUrl = startSilentHttpsServer()
            val properties = FrankfurterProperties("ECB", baseUrl, configuredTimeout("connect-timeout"), Duration.ofMillis(300))
            val client = FrankfurterConfig().exchangeRateClient(properties, clock, ObservationRegistry.NOOP)

            // when
            val startedAt = System.nanoTime()
            val failure = shouldThrow<ExchangeRateException> { client.fetch("JPY", setOf("KRW"), date) }
            val elapsed = Duration.ofNanos(System.nanoTime() - startedAt)

            // then
            assertSoftly {
                failure.reason shouldBe ExchangeRateFailureReason.READ_TIMEOUT
                elapsed shouldBeLessThan Duration.ofSeconds(3)
            }
        }

        test("HTTPS 연결 준비가 1초를 넘게 걸려도 설정 파일의 연결 대기 시간 안이면 요청을 끊지 않고 기다린다") {
            // given
            val baseUrl = startSilentHttpsServer()
            val properties =
                FrankfurterProperties("ECB", baseUrl, configuredTimeout("connect-timeout"), configuredTimeout("read-timeout"))
            val client = FrankfurterConfig().exchangeRateClient(properties, clock, ObservationRegistry.NOOP)

            // when
            // 서버를 닫으면 끝나는 호출입니다. 결과는 확인하지 않고 1.5초 뒤에도 끝나지 않았는지만 봅니다.
            val call = CompletableFuture.runAsync { runCatching { client.fetch("JPY", setOf("KRW"), date) } }
            Thread.sleep(1_500)

            // then
            call.isDone shouldBe false
        }
    })
