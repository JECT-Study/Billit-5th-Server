package com.ject.module.notification.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.module.member.domain.PlatformType
import com.ject.module.notification.domain.NotificationSettings
import com.ject.support.IntegrationTestSupport
import com.nimbusds.jwt.SignedJWT
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class UpdateNotificationSettingsUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var updateNotificationSettingsUseCase: UpdateNotificationSettingsUseCase

    @Autowired
    private lateinit var getNotificationSettingsUseCase: GetNotificationSettingsUseCase

    @Autowired
    private lateinit var registerPushTokenUseCase: RegisterPushTokenUseCase

    @Autowired
    private lateinit var authTokenCreator: AuthTokenCreator

    private val memberIds = mutableListOf<Long>()
    private val policyIds = mutableListOf<Long>()
    private val pushTokens = mutableListOf<String>()

    init {
        afterEach {
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM member_consent WHERE member_id = ?", id)
                jdbc.update("DELETE FROM push_device WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM login_history WHERE member_id = ?", id)
                jdbc.update("DELETE FROM notification_setting WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            pushTokens.forEach { token -> jdbc.update("DELETE FROM push_ticket WHERE push_token = ?", token) }
            policyIds.forEach { id -> jdbc.update("DELETE FROM policy WHERE id = ?", id) }
            memberIds.clear()
            policyIds.clear()
            pushTokens.clear()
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

        test("네 설정이 모두 꺼지면 그 회원의 모든 세션의 푸시 토큰을 지운다") {
            // given
            val memberId = createMember()
            registerDevice(memberId, "ExponentPushToken[phone]")
            registerDevice(memberId, "ExponentPushToken[tablet]")

            // when
            updateNotificationSettingsUseCase.update(memberId, false, false, false)

            // then
            deviceCount(memberId) shouldBe 0
        }

        test("네 설정 중 하나라도 켜져 있으면 푸시 토큰을 유지한다") {
            // given
            val memberId = createMember()
            registerDevice(memberId, "ExponentPushToken[phone]")

            // when
            updateNotificationSettingsUseCase.update(memberId, false, false, null)

            // then
            deviceCount(memberId) shouldBe 1
        }

        test("마케팅 알림만 켜진 회원이 나머지 세 설정을 끄면 푸시 토큰을 유지한다") {
            // given
            val memberId = createMember()
            jdbc.update("UPDATE member SET marketing_push_agreed_at = now() WHERE id = ?", memberId)
            registerDevice(memberId, "ExponentPushToken[phone]")

            // when
            updateNotificationSettingsUseCase.update(memberId, false, false, false)

            // then
            deviceCount(memberId) shouldBe 1
        }

        test("세 설정이 꺼진 회원이 마케팅 알림을 끄면 푸시 토큰을 지운다") {
            // given
            val memberId = createMember()
            createMarketingPolicy()
            jdbc.update("UPDATE member SET marketing_push_agreed_at = now() WHERE id = ?", memberId)
            registerDevice(memberId, "ExponentPushToken[phone]")
            updateNotificationSettingsUseCase.update(memberId, false, false, false)

            // when
            updateNotificationSettingsUseCase.update(memberId, null, null, null, false, PlatformType.IOS, "1.0.0")

            // then
            deviceCount(memberId) shouldBe 0
        }

        test("설정을 바꾼 적이 없는 회원이 설정 하나만 끄면 푸시 토큰을 유지한다") {
            // given
            val memberId = createMember()
            registerDevice(memberId, "ExponentPushToken[phone]")

            // when
            updateNotificationSettingsUseCase.update(memberId, null, null, false)

            // then
            deviceCount(memberId) shouldBe 1
        }

        test("모든 필드를 생략하면 푸시 토큰을 지우지 않는다") {
            // given
            val memberId = createMember()
            updateNotificationSettingsUseCase.update(memberId, false, false, false)
            registerDevice(memberId, "ExponentPushToken[late]")

            // when
            updateNotificationSettingsUseCase.update(memberId, null, null, null)

            // then
            deviceCount(memberId) shouldBe 1
        }

        test("푸시 토큰을 지워도 영수증을 기다리는 티켓은 유지한다") {
            // given
            val memberId = createMember()
            registerDevice(memberId, "ExponentPushToken[phone]")
            jdbc.update(
                "INSERT INTO push_ticket (id, push_token, created_at) VALUES (?, ?, now())",
                "ticket-${UUID.randomUUID()}",
                "ExponentPushToken[phone]",
            )

            // when
            updateNotificationSettingsUseCase.update(memberId, false, false, false)

            // then
            assertSoftly {
                deviceCount(memberId) shouldBe 0
                jdbc.queryForObject(
                    "SELECT count(*) FROM push_ticket WHERE push_token = ?",
                    Long::class.java,
                    "ExponentPushToken[phone]",
                ) shouldBe
                    1
            }
        }

        test("토큰 삭제가 실패하면 설정 변경도 롤백한다") {
            // given
            val memberId = createMember()
            registerDevice(memberId, "ExponentPushToken[phone]")
            jdbc.execute(
                "CREATE FUNCTION fail_push_device_delete() RETURNS trigger AS " +
                    "\$\$ BEGIN RAISE EXCEPTION 'push_device 삭제 실패'; END; \$\$ LANGUAGE plpgsql",
            )
            jdbc.execute(
                "CREATE TRIGGER fail_push_device_delete BEFORE DELETE ON push_device " +
                    "FOR EACH ROW WHEN (OLD.member_id = $memberId) EXECUTE FUNCTION fail_push_device_delete()",
            )

            // when
            val failure =
                try {
                    runCatching { updateNotificationSettingsUseCase.update(memberId, false, false, false) }.exceptionOrNull()
                } finally {
                    jdbc.execute("DROP TRIGGER fail_push_device_delete ON push_device")
                    jdbc.execute("DROP FUNCTION fail_push_device_delete()")
                }

            // then
            assertSoftly {
                (failure != null) shouldBe true
                jdbc.queryForObject("SELECT count(*) FROM notification_setting WHERE member_id = ?", Long::class.java, memberId) shouldBe 0
                deviceCount(memberId) shouldBe 1
            }
        }

        test("설정을 모두 끈 뒤 하나를 다시 켜도 지운 토큰은 복원하지 않는다") {
            // given
            val memberId = createMember()
            registerDevice(memberId, "ExponentPushToken[phone]")
            updateNotificationSettingsUseCase.update(memberId, false, false, false)

            // when
            updateNotificationSettingsUseCase.update(memberId, true, null, null)

            // then
            deviceCount(memberId) shouldBe 0
        }

        test("설정 변경과 토큰 등록이 동시에 요청되어도 두 요청 모두 성공한다") {
            repeat(REPEAT_COUNT) {
                // given
                val memberId = createMember()
                val sessionId = sessionId(authTokenCreator.createMemberTokens(memberId).accessToken)
                val pushToken = "ExponentPushToken[race-${UUID.randomUUID()}]"
                pushTokens.add(pushToken)
                val barrier = CyclicBarrier(2)
                val executor = Executors.newFixedThreadPool(2)

                // when
                val failures =
                    try {
                        listOf<() -> Unit>(
                            { updateNotificationSettingsUseCase.update(memberId, false, false, false) },
                            { registerPushTokenUseCase.register(memberId, sessionId, pushToken) },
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
                failures shouldBe listOf(null, null)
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

    private fun registerDevice(
        memberId: Long,
        pushToken: String,
    ) {
        val sessionId = sessionId(authTokenCreator.createMemberTokens(memberId).accessToken)
        pushTokens.add(pushToken)
        registerPushTokenUseCase.register(memberId, sessionId, pushToken)
    }

    private fun deviceCount(memberId: Long): Long =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM push_device WHERE member_id = ?", Long::class.java, memberId))

    private fun sessionId(token: String): UUID = UUID.fromString(SignedJWT.parse(token).jwtClaimsSet.getStringClaim("sid"))

    private fun createMarketingPolicy() {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO policy (type, version, title, content, is_required, effective_at, created_at) " +
                        "VALUES ('MARKETING', ?, '마케팅 수신', '내용', false, now() - interval '1 day', now()) RETURNING id",
                    Long::class.java,
                    "upd-${System.nanoTime()}".take(20),
                ),
            )
        policyIds.add(id)
    }

    companion object {
        private const val REPEAT_COUNT = 10
    }
}
