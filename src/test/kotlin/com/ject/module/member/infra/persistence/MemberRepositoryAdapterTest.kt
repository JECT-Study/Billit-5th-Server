package com.ject.module.member.infra.persistence

import com.ject.module.member.domain.AuthProvider
import com.ject.module.member.domain.MemberRepository
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException

class MemberRepositoryAdapterTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var memberRepository: MemberRepository

    private val providerUserIds = mutableListOf<String>()

    init {
        afterEach {
            providerUserIds.forEach { jdbc.update("DELETE FROM member WHERE social_provider_user_id = ?", it) }
            providerUserIds.clear()
        }

        test("가입 중 회원 저장이 소셜 계정 중복이 아닌 무결성 오류로 실패하면 null 대신 오류를 그대로 던진다") {
            // given
            val tooLongProviderUserId = "x".repeat(256)
            providerUserIds.add(tooLongProviderUserId)

            // when
            val failure =
                shouldThrow<DataIntegrityViolationException> {
                    memberRepository.createPendingMember(AuthProvider.GOOGLE, tooLongProviderUserId)
                }

            // then
            assertSoftly {
                failure.message.orEmpty().contains("uq_member_social_provider_social_provider_user_id") shouldBe false
                countMembers(tooLongProviderUserId) shouldBe 0
            }
        }

        test("가입 중 회원은 이름과 나이 컬럼이 없는 member 테이블에 저장된다") {
            // given
            val providerUserId = "member-without-name-age"
            providerUserIds.add(providerUserId)

            // when
            val memberId = memberRepository.createPendingMember(AuthProvider.GOOGLE, providerUserId)

            // then
            assertSoftly {
                (memberId != null) shouldBe true
                countMembers(providerUserId) shouldBe 1
                memberColumns().intersect(setOf("name", "age")) shouldBe emptySet()
            }
        }
    }

    private fun memberColumns(): Set<String> =
        jdbc
            .queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = 'member'",
                String::class.java,
            ).filterNotNull()
            .toSet()

    private fun countMembers(providerUserId: String): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM member WHERE social_provider_user_id = ?", Int::class.java, providerUserId))
}
