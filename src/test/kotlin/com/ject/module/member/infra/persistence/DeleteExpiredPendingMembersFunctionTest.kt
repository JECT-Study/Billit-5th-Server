package com.ject.module.member.infra.persistence

import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

/** pg_cron 작업이 호출하는 DB 함수 `delete_expired_pending_members`가 지우는 회원과 남기는 회원을 실제 PostgreSQL에서 확인합니다. */
class DeleteExpiredPendingMembersFunctionTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val memberIds = mutableListOf<Long>()

    init {
        afterEach {
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM apple_refresh_token WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
        }

        test("마지막 가입 전용 토큰 발급 시각이 보관 시간 경계와 같거나 앞선 가입 중 회원만 지우고 지운 회원 수를 반환한다") {
            // given
            // 한 트랜잭션 안에서는 now()가 같으므로, 회원의 발급 시각과 함수의 기준 시각을 같은 now()로 맞춥니다.
            val (deletedCount, memberCountChange) =
                checkNotNull(
                    transactionTemplate.execute {
                        createMember("before-boundary", "PENDING", issuedAt = "now() - INTERVAL '24 hours' - INTERVAL '1 microsecond'")
                        createMember("at-boundary", "PENDING", issuedAt = "now() - INTERVAL '24 hours'")
                        createMember("after-boundary", "PENDING", issuedAt = "now() - INTERVAL '24 hours' + INTERVAL '1 microsecond'")
                        createMember("not-recorded", "PENDING", issuedAt = "NULL")
                        createMember("active", "ACTIVE", issuedAt = "now() - INTERVAL '48 hours'")
                        createMember("withdrawn", "WITHDRAWN", issuedAt = "now() - INTERVAL '48 hours'")
                        val memberCountBefore = countAllMembers()

                        // when
                        val deletedCount = deleteExpiredPendingMembers("24 hours")

                        deletedCount to memberCountBefore - countAllMembers()
                    },
                )

            // then
            assertSoftly {
                remainingMembers() shouldBe setOf("after-boundary", "not-recorded", "active", "withdrawn")
                deletedCount shouldBe memberCountChange
            }
        }

        test("지우는 가입 중 회원의 애플 Refresh Token을 함께 지우고 남는 회원의 토큰은 남긴다") {
            // given
            val expiredId = createMember("expired", "PENDING", issuedAt = "now() - INTERVAL '25 hours'")
            val recentId = createMember("recent", "PENDING", issuedAt = "now() - INTERVAL '23 hours'")
            insertAppleRefreshToken(expiredId)
            insertAppleRefreshToken(recentId)

            // when
            deleteExpiredPendingMembers("24 hours")

            // then
            assertSoftly {
                remainingMembers() shouldBe setOf("recent")
                countAppleRefreshTokens(expiredId) shouldBe 0
                countAppleRefreshTokens(recentId) shouldBe 1
            }
        }

        test("기준 시각이 가입 전용 토큰 유효 기간 안쪽이 되는 보관 시간은 거절해 회원을 지우지 않는다") {
            // given
            val registrationTokenTtlSeconds = AuthTokenCreator.REGISTRATION_TOKEN_TTL.toSeconds()
            createMember("valid-token", "PENDING", issuedAt = "now() - INTERVAL '1 minute'")
            createMember("expired", "PENDING", issuedAt = "now() - INTERVAL '25 hours'")
            // 마지막 값은 INTERVAL끼리 비교하면 5일(1년 = 360일)이지만 실제 기준 시각은 지금이거나 지금보다 뒤입니다.
            val rejectedRetentions = listOf(null, "$registrationTokenTtlSeconds seconds", "0", "-1 hour", "-1 year 365 days")

            // when
            val sqlStates =
                rejectedRetentions.map { retention ->
                    val failure = shouldThrow<DataAccessException> { deleteExpiredPendingMembers(retention) }
                    (failure.rootCause as SQLException).sqlState
                }

            // then
            assertSoftly {
                sqlStates shouldBe rejectedRetentions.map { INVALID_PARAMETER_VALUE_SQL_STATE }
                remainingMembers() shouldBe setOf("valid-token", "expired")
            }
        }

        test("보관 시간이 가입 전용 토큰 유효 기간보다 길면 그 시간이 지난 가입 중 회원만 지운다") {
            // given
            val registrationTokenTtlSeconds = AuthTokenCreator.REGISTRATION_TOKEN_TTL.toSeconds()
            createMember("valid-token", "PENDING", issuedAt = "now() - INTERVAL '1 minute'")
            createMember("expired", "PENDING", issuedAt = "now() - INTERVAL '25 hours'")

            // when
            deleteExpiredPendingMembers("${registrationTokenTtlSeconds + 1} seconds")

            // then
            remainingMembers() shouldBe setOf("valid-token")
        }

        test("가입 중 회원을 참조하는 다른 행이 남아 있으면 실패하고 아무 회원도 지우지 않는다") {
            // given
            val expiredId = createMember("expired", "PENDING", issuedAt = "now() - INTERVAL '25 hours'")
            val referencedId = createMember("referenced", "PENDING", issuedAt = "now() - INTERVAL '25 hours'")
            insertAppleRefreshToken(expiredId)
            jdbc.update(
                "INSERT INTO auth_session (id, member_id, refresh_token_hash, refresh_token_expires_at, version, created_at, updated_at) " +
                    "VALUES (gen_random_uuid(), ?, repeat('0', 64), now(), 0, now(), now())",
                referencedId,
            )

            // when
            shouldThrow<DataIntegrityViolationException> { deleteExpiredPendingMembers("24 hours") }

            // then
            assertSoftly {
                remainingMembers() shouldBe setOf("expired", "referenced")
                countAppleRefreshTokens(expiredId) shouldBe 1
            }
        }

        test("삭제가 회원 행 잠금을 기다리는 동안 가입 전용 토큰을 다시 발급받은 회원과 그 애플 Refresh Token은 지우지 않는다") {
            // given
            val memberId = createMember("reissued", "PENDING", issuedAt = "now() - INTERVAL '25 hours'")
            insertAppleRefreshToken(memberId)
            val memberCountBefore = countAllMembers()
            val executor = Executors.newSingleThreadExecutor()

            // when
            val deletedCount =
                try {
                    dataSource.connection.use { connection ->
                        connection.autoCommit = false
                        // 소셜 로그인이 발급 시각을 기록하는 UPDATE를 커밋하기 전 상태입니다.
                        connection.createStatement().use {
                            it.execute(
                                "UPDATE member SET registration_token_issued_at = now(), updated_at = now() " +
                                    "WHERE id = $memberId AND status = 'PENDING'",
                            )
                        }
                        val deletion = executor.submit(Callable { deleteExpiredPendingMembers("24 hours") })
                        awaitLockWaiters(connection)
                        connection.commit()
                        deletion.get(20, TimeUnit.SECONDS)
                    }
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                remainingMembers() shouldBe setOf("reissued")
                countAppleRefreshTokens(memberId) shouldBe 1
                deletedCount shouldBe memberCountBefore - countAllMembers()
            }
        }

        test("삭제가 회원 행 잠금을 기다리는 동안 가입을 완료한 회원과 그 애플 Refresh Token은 지우지 않는다") {
            // given
            val memberId = createMember("completed", "PENDING", issuedAt = "now() - INTERVAL '25 hours'")
            insertAppleRefreshToken(memberId)
            val memberCountBefore = countAllMembers()
            val executor = Executors.newSingleThreadExecutor()

            // when
            val deletedCount =
                try {
                    dataSource.connection.use { connection ->
                        connection.autoCommit = false
                        // 가입 완료가 회원을 가입 완료로 바꾸는 UPDATE를 커밋하기 전 상태입니다.
                        connection.createStatement().use {
                            it.execute(
                                "UPDATE member SET status = 'ACTIVE', nickname = '지훈', updated_at = now() " +
                                    "WHERE id = $memberId AND status = 'PENDING'",
                            )
                        }
                        val deletion = executor.submit(Callable { deleteExpiredPendingMembers("24 hours") })
                        awaitLockWaiters(connection)
                        connection.commit()
                        deletion.get(20, TimeUnit.SECONDS)
                    }
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                remainingMembers() shouldBe setOf("completed")
                countAppleRefreshTokens(memberId) shouldBe 1
                deletedCount shouldBe memberCountBefore - countAllMembers()
            }
        }
    }

    /** 함수는 DB의 모든 가입 중 회원을 대상으로 하므로, 반환값은 고정된 수가 아니라 실제로 줄어든 회원 수와 비교합니다. */
    private fun deleteExpiredPendingMembers(retention: String?): Int =
        checkNotNull(jdbc.queryForObject("SELECT delete_expired_pending_members(CAST(? AS INTERVAL))", Int::class.java, retention))

    /** [issuedAt]은 마지막 가입 전용 토큰 발급 시각을 정하는 SQL 식입니다. [label]은 남은 회원을 구분하는 외부 사용자 ID의 뒷부분입니다. */
    private fun createMember(
        label: String,
        status: String,
        issuedAt: String,
    ): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member " +
                        "(social_provider, social_provider_user_id, status, registration_token_issued_at, created_at, updated_at) " +
                        "VALUES ('APPLE', ?, CAST(? AS member_status), $issuedAt, now(), now()) RETURNING id",
                    Long::class.java,
                    "$PROVIDER_USER_ID_PREFIX$label",
                    status,
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun insertAppleRefreshToken(memberId: Long) {
        jdbc.update(
            "INSERT INTO apple_refresh_token (member_id, encrypted_refresh_token, created_at, updated_at) VALUES (?, 'encrypted', now(), now())",
            memberId,
        )
    }

    private fun countAllMembers(): Int = checkNotNull(jdbc.queryForObject("SELECT count(*) FROM member", Int::class.java))

    private fun countAppleRefreshTokens(memberId: Long): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM apple_refresh_token WHERE member_id = ?", Int::class.java, memberId))

    /** 이 테스트가 만든 회원 중 남아 있는 회원의 label입니다. */
    private fun remainingMembers(): Set<String> =
        jdbc
            .queryForList(
                "SELECT social_provider_user_id FROM member WHERE social_provider_user_id LIKE ?",
                String::class.java,
                "$PROVIDER_USER_ID_PREFIX%",
            ).filterNotNull()
            .map { it.removePrefix(PROVIDER_USER_ID_PREFIX) }
            .toSet()

    companion object {
        private const val PROVIDER_USER_ID_PREFIX = "pending-member-deletion-"
        private const val INVALID_PARAMETER_VALUE_SQL_STATE = "22023"
    }
}
