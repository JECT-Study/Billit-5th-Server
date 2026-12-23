package com.ject.support

import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.time.Instant
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit

@ActiveProfiles("test")
@SpringBootTest
abstract class IntegrationTestSupport : FunSpec() {
    init {
        extensions(SpringExtension())
    }

    @Autowired
    protected lateinit var jdbc: JdbcTemplate

    @Autowired
    @Qualifier("eventExecutor")
    private lateinit var eventExecutor: ThreadPoolTaskExecutor

    @Autowired
    @Qualifier("pushExecutor")
    private lateinit var pushExecutor: ThreadPoolTaskExecutor

    /**
     * 정산 확정, 정산 취소, 수령 확인과 지출 저장은 커밋 뒤 비동기로 알림을 저장합니다.
     * 이런 처리를 실행한 테스트는 정산과 지출을 지우기 전에 이 메서드로 알림 저장이 끝나기를 기다렸다가 알림을 모두 지웁니다.
     */
    protected fun deleteNotificationsAfterAsyncEvents() {
        awaitAsyncEvents()
        jdbc.update("DELETE FROM notification")
    }

    /**
     * 커밋 뒤 비동기로 실행하는 이벤트 처리와 그 처리가 넘긴 푸시 발송이 모두 끝날 때까지 기다립니다. 각 풀을 최대 10초씩 기다립니다.
     *
     * worker가 큐에서 작업을 꺼낸 뒤 실행을 시작하기 전에는 executor의 작업 수 통계가 그 작업을 세지 않으므로 통계로 끝을 판단하지 않습니다.
     * 대신 worker 수만큼 대기 작업을 큐 끝에 넣고 모두 같은 지점에서 만나기를 기다립니다. 큐는 순서대로 실행되고 앞선 작업을 실행 중인 worker는 이 지점에 오지 못하므로,
     * 모두 만났다면 그 앞에 넣은 작업은 모두 끝났습니다. 이벤트 처리가 푸시 발송을 넘기므로 이벤트 풀을 먼저 비운 뒤 푸시 풀을 비웁니다.
     */
    protected fun awaitAsyncEvents() {
        drain(eventExecutor)
        drain(pushExecutor)
    }

    private fun drain(executor: ThreadPoolTaskExecutor) {
        val workers = executor.corePoolSize
        val rendezvous = CyclicBarrier(workers)
        val waits = List(workers) { executor.submit { rendezvous.await(10, TimeUnit.SECONDS) } }
        waits.forEach { it.get(10, TimeUnit.SECONDS) }
    }

    /**
     * [lockHolder] 연결이 쥔 잠금을 직접 또는 다른 대기 세션을 거쳐 기다리는 세션이 [waiters]개가 될 때까지 최대 10초 기다립니다.
     * 같은 행을 기다리는 두 번째 요청은 첫 대기 세션에 막힌 것으로 보이므로 대기 관계를 따라가며 셉니다.
     */
    protected fun awaitLockWaiters(
        lockHolder: Connection,
        waiters: Int = 1,
    ) {
        val holderPid =
            lockHolder.createStatement().use { statement ->
                statement.executeQuery("SELECT pg_backend_pid()").use {
                    it.next()
                    it.getInt(1)
                }
            }
        awaitLockWaiters(holderPid, waiters)
    }

    /** 잠금을 쥔 세션을 연결 대신 PostgreSQL 백엔드 프로세스 ID [holderPid]로 지정합니다. 애플리케이션 트랜잭션이 쥔 잠금을 기다릴 때 씁니다. */
    protected fun awaitLockWaiters(
        holderPid: Int,
        waiters: Int = 1,
    ) {
        val deadline = Instant.now().plusSeconds(10)
        while (countLockWaiters(holderPid) < waiters) {
            check(Instant.now().isBefore(deadline)) { "행 잠금을 기다리는 요청이 ${waiters}개가 되지 않았습니다." }
            Thread.sleep(20)
        }
    }

    private fun countLockWaiters(holderPid: Int): Long =
        checkNotNull(
            jdbc.queryForObject(
                "WITH RECURSIVE waiter(pid) AS (" +
                    "SELECT pid FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)) " +
                    "UNION SELECT a.pid FROM pg_stat_activity a JOIN waiter w ON w.pid = ANY(pg_blocking_pids(a.pid))" +
                    ") SELECT count(*) FROM waiter",
                Long::class.java,
                holderPid,
            ),
        )

    companion object {
        private const val STORAGE_BUCKET = "billit-test"

        // 캐시된 Spring 컨텍스트마다 커넥션 풀(기본 10개)을 두므로, 컨텍스트가 10개를 넘어도 기본 한도(100)에 막히지 않게 늘립니다.
        private val postgres =
            PostgreSQLContainer("postgres:17-alpine")
                .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=300")
                .apply { start() }

        private val redis =
            GenericContainer("redis:7.4-alpine")
                .withExposedPorts(6379)
                .apply { start() }

        private val s3 =
            GenericContainer("adobe/s3mock:5.2.3")
                .withExposedPorts(9090)
                .withEnv("COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS", STORAGE_BUCKET)
                .waitingFor(Wait.forHttp("/favicon.ico").forPort(9090).forStatusCode(200))
                .apply { start() }

        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { postgres.jdbcUrl }
            registry.add("spring.datasource.username") { postgres.username }
            registry.add("spring.datasource.password") { postgres.password }
            registry.add("spring.data.redis.host") { redis.host }
            registry.add("spring.data.redis.port") { redis.getMappedPort(6379) }
            registry.add("app.storage.enabled") { true }
            registry.add("app.storage.s3.endpoint") { "http://${s3.host}:${s3.getMappedPort(9090)}" }
            registry.add("app.storage.s3.bucket") { STORAGE_BUCKET }
            registry.add("app.storage.s3.region") { "us-east-1" }
            registry.add("app.storage.s3.access-key") { "test" }
            registry.add("app.storage.s3.secret-key") { "test" }
        }
    }
}
