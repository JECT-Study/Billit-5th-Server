package com.ject.module.exchangerate.infra.persistence

import com.ject.module.exchangerate.domain.ReferenceExchangeRateCollectionRepository
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class ReferenceExchangeRateCollectionRepositoryAdapterTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var collectionRepository: ReferenceExchangeRateCollectionRepository

    private val provider = "TEST_ECB"
    private val rateDate = LocalDate.parse("2026-11-07")
    private val now = Instant.parse("2026-11-08T18:00:00Z")
    private val leaseExpiresAt = now.plusSeconds(600)

    init {
        afterEach {
            jdbc.update("DELETE FROM reference_exchange_rate_collection WHERE provider = ?", provider)
        }

        test("처음 요청하면 실행권을 얻고, 만료 전에 다시 요청하면 얻지 못한다") {
            // when
            val first = collectionRepository.acquireLease(provider, rateDate, leaseExpiresAt, now)
            val second = collectionRepository.acquireLease(provider, rateDate, leaseExpiresAt.plusSeconds(600), now.plusSeconds(599))

            // then
            assertSoftly {
                first shouldBe true
                second shouldBe false
                findLeaseExpiresAt() shouldBe leaseExpiresAt
            }
        }

        test("실행권이 만료되고 수집을 마치지 않았으면 다른 실행이 새 만료 시각으로 실행권을 얻는다") {
            // given
            collectionRepository.acquireLease(provider, rateDate, leaseExpiresAt, now)
            val takeOverAt = leaseExpiresAt
            val newExpiresAt = takeOverAt.plusSeconds(600)

            // when
            val taken = collectionRepository.acquireLease(provider, rateDate, newExpiresAt, takeOverAt)

            // then
            assertSoftly {
                taken shouldBe true
                findLeaseExpiresAt() shouldBe newExpiresAt
                jdbc.queryForObject(
                    "SELECT count(*) FROM reference_exchange_rate_collection WHERE provider = ?",
                    Long::class.java,
                    provider,
                ) shouldBe
                    1L
            }
        }

        test("수집을 마친 날짜는 실행권이 만료돼도 다시 얻지 못하고 완료 시각을 바꾸지 않는다") {
            // given
            collectionRepository.acquireLease(provider, rateDate, leaseExpiresAt, now)
            val completedAt = now.plusSeconds(30)

            // when
            val completed = collectionRepository.complete(provider, rateDate, completedAt)
            val completedAgain = collectionRepository.complete(provider, rateDate, completedAt.plusSeconds(60))
            val acquired =
                collectionRepository.acquireLease(
                    provider,
                    rateDate,
                    leaseExpiresAt.plusSeconds(3600),
                    leaseExpiresAt.plusSeconds(60),
                )

            // then
            assertSoftly {
                completed shouldBe true
                completedAgain shouldBe false
                acquired shouldBe false
                jdbc
                    .queryForObject(
                        "SELECT completed_at FROM reference_exchange_rate_collection WHERE provider = ?",
                        java.sql.Timestamp::class.java,
                        provider,
                    )?.toInstant() shouldBe completedAt
            }
        }

        test("수집을 마친 날짜만 범위 안에서 조회한다") {
            // given
            val dates = (0L until 4L).map { rateDate.plusDays(it) }
            dates.forEach { collectionRepository.acquireLease(provider, it, leaseExpiresAt, now) }
            collectionRepository.complete(provider, dates[0], now)
            collectionRepository.complete(provider, dates[2], now)
            collectionRepository.complete(provider, dates[3], now)

            // when
            val completed = collectionRepository.findCompletedRateDates(provider, dates[0], dates[2])

            // then
            completed shouldBe setOf(dates[0], dates[2])
        }

        test("같은 날짜의 실행권을 동시에 요청하면 한 요청만 얻는다") {
            // given
            val threads = 8
            val executor = Executors.newFixedThreadPool(threads)
            val ready = CountDownLatch(threads)
            val start = CountDownLatch(1)

            // when
            val futures =
                (1..threads).map {
                    executor.submit<Boolean> {
                        ready.countDown()
                        start.await()
                        collectionRepository.acquireLease(provider, rateDate, leaseExpiresAt, now)
                    }
                }
            ready.await()
            start.countDown()
            val results = futures.map { it.get() }
            executor.shutdown()

            // then
            assertSoftly {
                results.count { it } shouldBe 1
                jdbc.queryForObject(
                    "SELECT count(*) FROM reference_exchange_rate_collection WHERE provider = ?",
                    Long::class.java,
                    provider,
                ) shouldBe
                    1L
            }
        }
    }

    private fun findLeaseExpiresAt(): Instant? =
        jdbc
            .queryForObject(
                "SELECT lease_expires_at FROM reference_exchange_rate_collection WHERE provider = ?",
                java.sql.Timestamp::class.java,
                provider,
            )?.toInstant()
}
