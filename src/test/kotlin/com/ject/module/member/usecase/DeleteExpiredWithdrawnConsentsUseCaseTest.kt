package com.ject.module.member.usecase

import com.ject.support.IntegrationTestSupport
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.convention.TestBean
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class DeleteExpiredWithdrawnConsentsUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var deleteExpiredWithdrawnConsentsUseCase: DeleteExpiredWithdrawnConsentsUseCase

    @TestBean(methodName = "fixedClock")
    private lateinit var clock: Clock

    private val memberIds = mutableListOf<Long>()
    private val policyIds = mutableListOf<Long>()

    init {
        afterEach {
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM member_consent WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            policyIds.forEach { id -> jdbc.update("DELETE FROM policy WHERE id = ?", id) }
            memberIds.clear()
            policyIds.clear()
        }

        test("탈퇴 시각이 1년 경계와 같거나 앞선 회원의 동의 기록만 지운다") {
            // given
            val policyId = createPolicy()
            val beforeBoundary = createMember(Instant.parse("2025-05-29T03:39:59.999999+09:00"))
            val atBoundary = createMember(Instant.parse("2025-05-29T03:40:00+09:00"))
            val afterBoundary = createMember(Instant.parse("2025-05-29T03:40:00.000001+09:00"))
            val active = createMember(null)
            listOf(beforeBoundary, atBoundary, afterBoundary, active).forEach { insertConsent(it, policyId) }

            // when
            deleteExpiredWithdrawnConsentsUseCase.delete()

            // then
            consentCount(beforeBoundary) shouldBe 0
            consentCount(atBoundary) shouldBe 0
            consentCount(afterBoundary) shouldBe 1
            consentCount(active) shouldBe 1
        }
    }

    private fun consentCount(memberId: Long): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM member_consent WHERE member_id = ?", Int::class.java, memberId))

    private fun insertConsent(
        memberId: Long,
        policyId: Long,
    ) {
        jdbc.update(
            "INSERT INTO member_consent (member_id, policy_id, agreed, source, platform, created_at) " +
                "VALUES (?, ?, true, 'SIGNUP', 'IOS', now())",
            memberId,
            policyId,
        )
    }

    private fun createPolicy(): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO policy (type, version, title, content, is_required, effective_at, created_at) " +
                        "VALUES ('TERMS', ?, '이용약관', '내용', true, now(), now()) RETURNING id",
                    Long::class.java,
                    "cleanup-${System.nanoTime()}".take(20),
                ),
            )
        policyIds.add(id)
        return id
    }

    private fun createMember(withdrawnAt: Instant?): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, withdrawn_at, created_at, updated_at) " +
                        "VALUES ('GOOGLE', CAST(? AS member_status), ?, now(), now()) RETURNING id",
                    Long::class.java,
                    if (withdrawnAt == null) "ACTIVE" else "WITHDRAWN",
                    withdrawnAt?.let(Timestamp::from),
                ),
            )
        memberIds.add(id)
        return id
    }

    companion object {
        @JvmStatic
        fun fixedClock(): Clock = Clock.fixed(Instant.parse("2026-05-29T03:40:00+09:00"), ZoneOffset.UTC)
    }
}
