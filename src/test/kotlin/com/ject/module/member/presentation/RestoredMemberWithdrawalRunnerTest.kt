package com.ject.module.member.presentation

import com.ject.module.member.usecase.WithdrawMemberUseCase
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.mockito.Mockito.doThrow
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.dao.QueryTimeoutException
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.util.UUID

class RestoredMemberWithdrawalRunnerTest : IntegrationTestSupport() {
    @MockitoSpyBean
    private lateinit var withdrawMemberUseCase: WithdrawMemberUseCase

    @Autowired
    private lateinit var restoredMemberWithdrawalRunner: RestoredMemberWithdrawalRunner

    private val memberIds = mutableListOf<Long>()

    init {
        afterEach {
            memberIds.forEach { jdbc.update("DELETE FROM member WHERE id = ?", it) }
            memberIds.clear()
        }

        test("복원으로 되살아난 회원 ID를 지정하면 이미 탈퇴한 회원은 건너뛰고 지정한 회원만 모두 탈퇴 처리한다") {
            // given
            val withdrawnMemberId = createMember()
            val restoredMemberId = createMember()
            createMember()
            withdrawMemberUseCase.withdraw(withdrawnMemberId, emptySet(), null)

            // when
            run(withdrawnMemberId, restoredMemberId)

            // then
            memberIds.map(::findStatus) shouldBe listOf("WITHDRAWN", "WITHDRAWN", "ACTIVE")
        }

        test("없는 회원과 가입 중 회원을 지정하면 건너뛰고 나머지 회원을 탈퇴 처리한다") {
            // given
            val pendingMemberId = createMember("PENDING")
            val restoredMemberId = createMember()

            // when
            run(Long.MAX_VALUE, pendingMemberId, restoredMemberId)

            // then
            memberIds.map(::findStatus) shouldBe listOf("PENDING", "WITHDRAWN")
        }

        test("탈퇴 처리에 실패하면 예외를 그대로 던져 서버가 켜지지 않게 한다") {
            // given
            val memberId = createMember()
            doThrow(QueryTimeoutException("timeout")).`when`(withdrawMemberUseCase).withdraw(memberId, emptySet(), null, RESTORED_AT)

            // when & then
            shouldThrow<QueryTimeoutException> { run(memberId) }
            findStatus(memberId) shouldBe "ACTIVE"
        }

        test("복원을 마친 뒤 가입한 회원은 지정한 ID와 같아도 탈퇴 처리하지 않는다") {
            // given
            val restoredMemberId = createMember(joinedAt = RESTORED_AT.minusMillis(1))
            createMember(joinedAt = RESTORED_AT)

            // when
            run(*memberIds.toLongArray())

            // then
            memberIds.first() shouldBe restoredMemberId
            memberIds.map(::findStatus) shouldBe listOf("WITHDRAWN", "ACTIVE")
        }

        listOf(
            "복원 시각이 없으면" to { id: Long -> "$id" },
            "복원 시각이 비어 있으면" to { id: Long -> "$id@" },
            "복원 시각이 미래이면" to { id: Long -> "$id@${Instant.now().plusSeconds(3600)}" },
            "회원 ID가 숫자가 아니면" to { id: Long -> "$id,없음@$RESTORED_AT" },
        ).forEach { (condition, target) ->
            test("$condition 아무 회원도 탈퇴 처리하지 않고 예외를 던져 서버가 켜지지 않게 한다") {
                // given
                val memberId = createMember()

                // when & then
                shouldThrow<Exception> { run(target(memberId)) }
                findStatus(memberId) shouldBe "ACTIVE"
            }
        }

        test("지정한 회원이 없으면 어떤 회원도 바꾸지 않는다") {
            // given
            val memberId = createMember()

            // when
            restoredMemberWithdrawalRunner.run(DefaultApplicationArguments())

            // then
            findStatus(memberId) shouldBe "ACTIVE"
        }
    }

    private fun run(vararg ids: Long) = run("${ids.joinToString(",")}@$RESTORED_AT")

    private fun run(target: String) =
        RestoredMemberWithdrawalRunner(withdrawMemberUseCase, Clock.systemUTC(), target).run(DefaultApplicationArguments())

    private fun findStatus(memberId: Long): String? =
        jdbc.queryForObject("SELECT status::text FROM member WHERE id = ?", String::class.java, memberId)

    private fun createMember(
        status: String = "ACTIVE",
        joinedAt: Instant = RESTORED_AT.minusSeconds(60),
    ): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, social_provider_user_id, nickname, status, created_at, updated_at) " +
                        "VALUES ('GOOGLE', ?, '여행하는고래', ?::member_status, ?, now()) RETURNING id",
                    Long::class.java,
                    UUID.randomUUID().toString(),
                    status,
                    Timestamp.from(joinedAt),
                ),
            )
        memberIds.add(id)
        return id
    }

    companion object {
        private val RESTORED_AT = Instant.parse("2026-12-01T00:00:00Z")
    }
}
