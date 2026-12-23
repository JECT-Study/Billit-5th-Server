package com.ject.module.member.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.member.domain.CompleteRegistrationCommand
import com.ject.module.member.domain.CompleteRegistrationCommand.PolicyAgreement
import com.ject.module.member.domain.MemberErrorCode
import com.ject.module.member.domain.PlatformType
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldMatch
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.oauth2.jwt.JwtDecoder
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

class CompleteRegistrationUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var completeRegistrationUseCase: CompleteRegistrationUseCase

    @Autowired
    @Qualifier("memberJwtDecoder")
    private lateinit var memberJwtDecoder: JwtDecoder

    @Autowired
    private lateinit var dataSource: DataSource

    private val memberIds = mutableListOf<Long>()

    private var ageId = 0L

    init {
        beforeEach {
            // 가입 완료는 현재 만 18세 이상 확인 약관이 있어야 한다.
            ageId = createPolicy("AGE", "v1", isRequired = false)
        }

        afterEach {
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM login_history WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member_consent WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
            jdbc.update("DELETE FROM policy")
        }

        test("서비스 이용약관과 선택 약관에 동의하고 가입을 완료하면 임의 닉네임, 국외 이전 동의 시각, 만 18세 확인을 포함한 동의 이력과 세션을 저장한다") {
            // given
            val memberId = createMember("PENDING")
            val termsId = createPolicy("TERMS", "v1", isRequired = true)
            val ocrId = createPolicy("OCR", "v1", isRequired = false)
            val usageId = createPolicy("USAGE_ANALYTICS", "v1", isRequired = false)
            val command =
                CompleteRegistrationCommand(
                    agreements =
                        listOf(
                            PolicyAgreement(termsId, agreed = true),
                            PolicyAgreement(ocrId, agreed = true),
                            PolicyAgreement(usageId, agreed = true),
                        ),
                    platform = PlatformType.IOS,
                    appVersion = "1.2.3",
                )

            // when
            val tokens = completeRegistrationUseCase.complete(memberId, command)

            // then
            val member = findMember(memberId)
            val isUpdatedAtChanged =
                jdbc.queryForObject(
                    "SELECT updated_at > created_at FROM member WHERE id = ?",
                    Boolean::class.java,
                    memberId,
                )
            val consents =
                jdbc.queryForList(
                    "SELECT policy_id, channel::text AS channel, agreed, source::text AS source, platform::text AS platform, app_version " +
                        "FROM member_consent WHERE member_id = ?",
                    memberId,
                )
            assertSoftly {
                member["status"] shouldBe "ACTIVE"
                (member["nickname"] as String) shouldMatch Regex("[가-힣]{1,10}")
                member["marketing_push_agreed_at"].shouldBeNull()
                member["ocr_agreed_at"].shouldNotBeNull()
                isUpdatedAtChanged shouldBe true
                consents.map {
                    listOf(
                        it["policy_id"],
                        it["channel"],
                        it["agreed"],
                        it["source"],
                        it["platform"],
                        it["app_version"],
                    )
                } shouldContainExactlyInAnyOrder
                    listOf(
                        listOf(termsId, null, true, "SIGNUP", "IOS", "1.2.3"),
                        listOf(ocrId, null, true, "SIGNUP", "IOS", "1.2.3"),
                        listOf(usageId, null, true, "SIGNUP", "IOS", "1.2.3"),
                        listOf(ageId, null, true, "SIGNUP", "IOS", "1.2.3"),
                    )
                countSessions(memberId) shouldBe 1
                memberJwtDecoder.decode(tokens.accessToken).subject shouldBe memberId.toString()
            }
        }

        test("선택 약관에 동의하지 않으면 거부 이력을 남기고 국외 이전 동의 시각은 저장하지 않는다") {
            // given
            val memberId = createMember("PENDING")
            val termsId = createPolicy("TERMS", "v1", isRequired = true)
            val ocrId = createPolicy("OCR", "v1", isRequired = false)
            val command =
                command(agreements = listOf(PolicyAgreement(termsId, agreed = true), PolicyAgreement(ocrId, agreed = false)))

            // when
            completeRegistrationUseCase.complete(memberId, command)

            // then
            val member = findMember(memberId)
            val consents =
                jdbc.queryForList(
                    "SELECT policy_id, channel::text AS channel, agreed FROM member_consent WHERE member_id = ?",
                    memberId,
                )
            assertSoftly {
                member["status"] shouldBe "ACTIVE"
                member["marketing_push_agreed_at"].shouldBeNull()
                member["ocr_agreed_at"].shouldBeNull()
                consents.map { listOf(it["policy_id"], it["channel"], it["agreed"]) } shouldContainExactlyInAnyOrder
                    listOf(listOf(termsId, null, true), listOf(ocrId, null, false), listOf(ageId, null, true))
            }
        }

        test("필수 약관에 동의하지 않으면 필수 약관 누락으로 거절하고 회원은 가입 중으로 남는다") {
            // given
            val memberId = createMember("PENDING")
            val termsId = createPolicy("TERMS", "v1", isRequired = true)
            val command = command(agreements = listOf(PolicyAgreement(termsId, agreed = false)))

            // when
            val exception = shouldThrow<BusinessException> { completeRegistrationUseCase.complete(memberId, command) }

            // then
            assertSoftly {
                exception.errorCode shouldBe MemberErrorCode.REQUIRED_AGREEMENT_MISSING
                findMember(memberId)["status"] shouldBe "PENDING"
                countRows("member_consent", memberId) shouldBe 0
                countSessions(memberId) shouldBe 0
            }
        }

        test("필수 약관을 요청에서 빼면 필수 약관 누락으로 거절한다") {
            // given
            val memberId = createMember("PENDING")
            createPolicy("TERMS", "v1", isRequired = true)
            val ocrId = createPolicy("OCR", "v1", isRequired = false)
            val command = command(agreements = listOf(PolicyAgreement(ocrId, agreed = true)))

            // when
            val exception = shouldThrow<BusinessException> { completeRegistrationUseCase.complete(memberId, command) }

            // then
            assertSoftly {
                exception.errorCode shouldBe MemberErrorCode.REQUIRED_AGREEMENT_MISSING
                findMember(memberId)["status"] shouldBe "PENDING"
            }
        }

        test("현재 버전이 아닌 약관에 동의하면 잘못된 요청으로 거절한다") {
            // given
            val memberId = createMember("PENDING")
            val oldTermsId = createPolicy("TERMS", "v1", isRequired = true, effectiveBefore = "2 days")
            createPolicy("TERMS", "v2", isRequired = true, effectiveBefore = "1 day")
            val command = command(agreements = listOf(PolicyAgreement(oldTermsId, agreed = true)))

            // when
            val exception = shouldThrow<BusinessException> { completeRegistrationUseCase.complete(memberId, command) }

            // then
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.INVALID_REQUEST
                findMember(memberId)["status"] shouldBe "PENDING"
            }
        }

        test("같은 약관을 두 번 보내면 잘못된 요청으로 거절한다") {
            // given
            val memberId = createMember("PENDING")
            val termsId = createPolicy("TERMS", "v1", isRequired = true)
            val command = command(agreements = listOf(PolicyAgreement(termsId, agreed = true), PolicyAgreement(termsId, agreed = true)))

            // when
            val exception = shouldThrow<BusinessException> { completeRegistrationUseCase.complete(memberId, command) }

            // then
            exception.errorCode shouldBe CommonErrorCode.INVALID_REQUEST
        }

        test("개인정보 처리방침과 마케팅 약관이 있어도 받지 않으므로 서비스 이용약관만으로 가입을 완료하고 마케팅은 꺼진 상태로 둔다") {
            // given
            val memberId = createMember("PENDING")
            val termsId = createPolicy("TERMS", "v1", isRequired = true)
            createPolicy("PRIVACY", "v1", isRequired = true)
            createPolicy("MARKETING", "v1", isRequired = false)

            // when
            completeRegistrationUseCase.complete(memberId, command(listOf(PolicyAgreement(termsId, agreed = true))))

            // then
            assertSoftly {
                findMember(memberId)["status"] shouldBe "ACTIVE"
                findMember(memberId)["marketing_push_agreed_at"].shouldBeNull()
                jdbc.queryForList(
                    "SELECT policy_id FROM member_consent WHERE member_id = ?",
                    Long::class.java,
                    memberId,
                ) shouldContainExactlyInAnyOrder
                    listOf(termsId, ageId)
            }
        }

        test("개인정보 처리방침이나 마케팅 약관에 동의하겠다고 보내면 잘못된 요청으로 거절한다") {
            // given
            val memberId = createMember("PENDING")
            val termsId = createPolicy("TERMS", "v1", isRequired = true)
            val marketingId = createPolicy("MARKETING", "v1", isRequired = false)

            // when
            val exception =
                shouldThrow<BusinessException> {
                    completeRegistrationUseCase.complete(
                        memberId,
                        command(listOf(PolicyAgreement(termsId, agreed = true), PolicyAgreement(marketingId, agreed = true))),
                    )
                }

            // then
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.INVALID_REQUEST
                findMember(memberId)["status"] shouldBe "PENDING"
            }
        }

        test("현재 만 18세 이상 확인 약관이 없으면 가입을 완료하지 않고 회원은 가입 중으로 남는다") {
            // given
            val memberId = createMember("PENDING")
            val termsId = createPolicy("TERMS", "v1", isRequired = true)
            jdbc.update("DELETE FROM policy WHERE type = 'AGE'::policy_type")

            // when
            val exception =
                shouldThrow<IllegalStateException> {
                    completeRegistrationUseCase.complete(memberId, command(listOf(PolicyAgreement(termsId, agreed = true))))
                }

            // then
            assertSoftly {
                exception.shouldNotBeNull()
                findMember(memberId)["status"] shouldBe "PENDING"
                countRows("member_consent", memberId) shouldBe 0
                countSessions(memberId) shouldBe 0
            }
        }

        test("임의 닉네임이 다른 회원의 닉네임과 같아도 가입을 완료한다") {
            // given
            val memberId = createMember("PENDING")
            val termsId = createPolicy("TERMS", "v1", isRequired = true)
            completeRegistrationUseCase.complete(memberId, command(listOf(PolicyAgreement(termsId, agreed = true))))
            val nickname = findMember(memberId)["nickname"] as String

            // when
            val otherMemberId = createMember("ACTIVE", nickname)

            // then
            findMember(otherMemberId)["nickname"] shouldBe nickname
        }

        test("회원을 가입 완료로 바꾼 뒤 동의 이력 저장이 실패하면 회원 변경까지 롤백하고 세션을 남기지 않는다") {
            // given
            val memberId = createMember("PENDING")
            val termsId = createPolicy("TERMS", "v1", isRequired = true)
            val command =
                command(agreements = listOf(PolicyAgreement(termsId, agreed = true)))
                    .copy(appVersion = "1".repeat(MEMBER_CONSENT_APP_VERSION_MAX_LENGTH + 1))

            // when
            val exception = shouldThrow<DataIntegrityViolationException> { completeRegistrationUseCase.complete(memberId, command) }

            // then
            val member = findMember(memberId)
            assertSoftly {
                exception.shouldNotBeNull()
                member["status"] shouldBe "PENDING"
                member["nickname"].shouldBeNull()
                countRows("member_consent", memberId) shouldBe 0
                countSessions(memberId) shouldBe 0
            }
        }

        test("이미 가입을 마친 회원이 다시 요청하면 저장된 가입 내용을 바꾸지 않고 새 세션의 토큰을 발급한다") {
            // given
            val memberId = createMember("PENDING")
            val termsId = createPolicy("TERMS", "v1", isRequired = true)
            val first = completeRegistrationUseCase.complete(memberId, command(listOf(PolicyAgreement(termsId, agreed = true))))
            val nickname = findMember(memberId)["nickname"]
            val retry = command(agreements = listOf(PolicyAgreement(termsId, agreed = true)))

            // when
            val second = completeRegistrationUseCase.complete(memberId, retry)

            // then
            assertSoftly {
                second.refreshToken shouldNotBe first.refreshToken
                memberJwtDecoder.decode(second.accessToken).subject shouldBe memberId.toString()
                findMember(memberId)["nickname"] shouldBe nickname
                countRows("member_consent", memberId) shouldBe 2
                countSessions(memberId) shouldBe 2
            }
        }

        test("같은 회원의 가입 완료 요청이 동시에 오면 가입 내용은 한 번만 저장하고 두 요청 모두 토큰을 발급한다") {
            // given
            val memberId = createMember("PENDING")
            val termsId = createPolicy("TERMS", "v1", isRequired = true)
            val command = command(agreements = listOf(PolicyAgreement(termsId, agreed = true)))
            val barrier = CyclicBarrier(2)
            val executor = Executors.newFixedThreadPool(2)

            // when
            val results =
                try {
                    (1..2)
                        .map {
                            executor.submit<Result<String>> {
                                barrier.await(5, TimeUnit.SECONDS)
                                runCatching { completeRegistrationUseCase.complete(memberId, command).accessToken }
                            }
                        }.map { it.get(10, TimeUnit.SECONDS) }
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                results.map { it.isSuccess } shouldBe listOf(true, true)
                findMember(memberId)["status"] shouldBe "ACTIVE"
                countRows("member_consent", memberId) shouldBe 2
                countSessions(memberId) shouldBe 2
            }
        }

        test("주기 삭제가 먼저 잠근 가입 중 회원의 가입 완료 요청은 삭제가 끝난 뒤 인증 실패로 거절하고 동의 이력과 세션을 남기지 않는다") {
            // given
            val memberId = createMember("PENDING")
            jdbc.update("UPDATE member SET registration_token_issued_at = now() - INTERVAL '25 hours' WHERE id = ?", memberId)
            val termsId = createPolicy("TERMS", "v1", isRequired = true)
            val executor = Executors.newSingleThreadExecutor()

            // when
            val exception =
                try {
                    dataSource.connection.use { connection ->
                        connection.autoCommit = false
                        // 주기 삭제가 회원 행을 지우고 아직 커밋하지 않은 상태입니다.
                        connection.createStatement().use { it.execute("SELECT delete_expired_pending_members(INTERVAL '24 hours')") }
                        val completion =
                            executor.submit(
                                Callable {
                                    shouldThrow<BusinessException> {
                                        completeRegistrationUseCase.complete(
                                            memberId,
                                            command(listOf(PolicyAgreement(termsId, agreed = true))),
                                        )
                                    }
                                },
                            )
                        awaitLockWaiters(connection)
                        connection.commit()
                        completion.get(20, TimeUnit.SECONDS)
                    }
                } finally {
                    executor.shutdownNow()
                }

            // then
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
                jdbc.queryForObject("SELECT count(*) FROM member WHERE id = ?", Int::class.java, memberId) shouldBe 0
                countRows("member_consent", memberId) shouldBe 0
                countSessions(memberId) shouldBe 0
            }
        }

        test("탈퇴 회원의 가입 완료 요청은 인증 실패로 거절한다") {
            // given
            val memberId = createMember("WITHDRAWN")

            // when
            val exception = shouldThrow<BusinessException> { completeRegistrationUseCase.complete(memberId, command()) }

            // then
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
                countSessions(memberId) shouldBe 0
            }
        }
    }

    private fun command(agreements: List<PolicyAgreement> = emptyList()): CompleteRegistrationCommand =
        CompleteRegistrationCommand(
            agreements = agreements,
            platform = PlatformType.ANDROID,
            appVersion = "1.0.0",
        )

    private fun createMember(
        status: String,
        nickname: String? = null,
    ): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, nickname, status, created_at, updated_at) " +
                        "VALUES ('GOOGLE', ?, ?::member_status, now() - interval '1 hour', now() - interval '1 hour') RETURNING id",
                    Long::class.java,
                    nickname,
                    status,
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun createPolicy(
        type: String,
        version: String,
        isRequired: Boolean,
        effectiveBefore: String = "1 hour",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO policy (type, version, title, content, is_required, effective_at, created_at) " +
                    "VALUES (?::policy_type, ?, ?, '약관 전문', ?, now() - ?::interval, now()) RETURNING id",
                Long::class.java,
                type,
                version,
                "$type $version",
                isRequired,
                effectiveBefore,
            ),
        )

    private fun findMember(memberId: Long): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT status::text AS status, nickname, marketing_push_agreed_at, ocr_agreed_at " +
                "FROM member WHERE id = ?",
            memberId,
        )

    private fun countSessions(memberId: Long): Int = countRows("auth_session", memberId)

    private fun countRows(
        table: String,
        memberId: Long,
    ): Int = checkNotNull(jdbc.queryForObject("SELECT count(*) FROM $table WHERE member_id = ?", Int::class.java, memberId))

    companion object {
        /** `member_consent.app_version`의 최대 길이입니다. */
        private const val MEMBER_CONSENT_APP_VERSION_MAX_LENGTH = 20
    }
}
