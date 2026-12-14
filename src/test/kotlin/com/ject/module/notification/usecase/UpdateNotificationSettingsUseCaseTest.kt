package com.ject.module.notification.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.notification.domain.NotificationSettings
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class UpdateNotificationSettingsUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var updateNotificationSettingsUseCase: UpdateNotificationSettingsUseCase

    @Autowired
    private lateinit var getNotificationSettingsUseCase: GetNotificationSettingsUseCase

    private val memberIds = mutableListOf<Long>()

    init {
        afterEach {
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM notification_setting WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
        }

        test("탈퇴한 회원이 설정을 바꾸면 401 COMMON_UNAUTHORIZED로 실패하고 설정 행을 만들지 않는다") {
            // given
            val memberId = withdrawnMember()

            // when
            val failure = shouldThrow<BusinessException> { updateNotificationSettingsUseCase.update(memberId, false, null, null) }

            // then
            assertSoftly {
                failure.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
                jdbc.queryForObject("SELECT count(*) FROM notification_setting WHERE member_id = ?", Long::class.java, memberId) shouldBe 0
            }
        }

        test("탈퇴한 회원이 모든 설정을 생략해도 401 COMMON_UNAUTHORIZED로 실패하고 설정 행을 만들지 않는다") {
            // given
            val memberId = withdrawnMember()

            // when
            val failure = shouldThrow<BusinessException> { updateNotificationSettingsUseCase.update(memberId, null, null, null) }

            // then
            assertSoftly {
                failure.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
                jdbc.queryForObject("SELECT count(*) FROM notification_setting WHERE member_id = ?", Long::class.java, memberId) shouldBe 0
            }
        }

        test("행이 없는 회원의 서로 다른 설정을 동시에 바꾸면 두 요청 모두 성공하고 두 변경이 모두 남는다") {
            repeat(REPEAT_COUNT) {
                // given
                val memberId = createMember()
                val barrier = CyclicBarrier(2)
                val executor = Executors.newFixedThreadPool(2)

                // when
                val failures =
                    try {
                        listOf<() -> Unit>(
                            { updateNotificationSettingsUseCase.update(memberId, false, null, null) },
                            { updateNotificationSettingsUseCase.update(memberId, null, null, false) },
                        ).map { task ->
                            executor.submit(
                                Callable {
                                    barrier.await()
                                    runCatching { task() }.exceptionOrNull()
                                },
                            )
                        }.map { it.get(30, TimeUnit.SECONDS) }
                    } finally {
                        executor.shutdown()
                    }

                // then
                assertSoftly {
                    failures shouldBe listOf(null, null)
                    getNotificationSettingsUseCase.get(memberId) shouldBe
                        NotificationSettings(settlementPushEnabled = false, receivedPushEnabled = true, expensePushEnabled = false)
                }
            }
        }
    }

    private fun withdrawnMember(): Long {
        val id = createMember()
        jdbc.update("UPDATE member SET status = 'WITHDRAWN', withdrawn_at = now() WHERE id = ?", id)
        return id
    }

    private fun createMember(): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, created_at, updated_at) VALUES ('GOOGLE', 'ACTIVE', now(), now()) RETURNING id",
                    Long::class.java,
                ),
            )
        memberIds.add(id)
        return id
    }

    companion object {
        private const val REPEAT_COUNT = 10
    }
}
