package com.ject.module.member.usecase

import com.ject.module.member.domain.PlatformType
import com.ject.module.member.domain.UpdateOptionalConsentsCommand
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class UpdateOptionalConsentsUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var updateOptionalConsentsUseCase: UpdateOptionalConsentsUseCase

    private val memberIds = mutableListOf<Long>()

    init {
        afterEach {
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM member_consent WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
            jdbc.update("DELETE FROM policy")
        }

        test("같은 회원이 같은 동의를 동시에 요청해도 동의 이력은 한 번만 추가한다") {
            // given
            val memberId = createMember()
            createPolicy("OCR")
            val command =
                UpdateOptionalConsentsCommand(
                    overseasTransferAgreed = true,
                    usageAnalyticsAgreed = null,
                    errorAnalyticsAgreed = null,
                    platform = PlatformType.IOS,
                    appVersion = "1.0.0",
                )
            val barrier = CyclicBarrier(2)
            val executor = Executors.newFixedThreadPool(2)

            // when
            val results =
                try {
                    (1..2)
                        .map {
                            executor.submit<Result<Boolean>> {
                                barrier.await(5, TimeUnit.SECONDS)
                                runCatching { updateOptionalConsentsUseCase.update(memberId, command).overseasTransferAgreed }
                            }
                        }.map { it.get(10, TimeUnit.SECONDS) }
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                results.map { it.getOrNull() } shouldBe listOf(true, true)
                jdbc.queryForObject("SELECT count(*) FROM member_consent WHERE member_id = ?", Int::class.java, memberId) shouldBe 1
            }
        }
    }

    private fun createMember(): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, nickname, status, created_at, updated_at) " +
                        "VALUES ('GOOGLE', '민지', 'ACTIVE', now(), now()) RETURNING id",
                    Long::class.java,
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun createPolicy(type: String): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO policy (type, version, title, content, is_required, effective_at, created_at) " +
                    "VALUES (?::policy_type, 'v1', ?, '약관 전문', false, now() - interval '1 hour', now()) RETURNING id",
                Long::class.java,
                type,
                type,
            ),
        )
}
