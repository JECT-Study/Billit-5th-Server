package com.ject.module.member.infra.persistence

import com.ject.module.member.domain.AuthProvider
import com.ject.module.member.domain.MemberRepository
import com.ject.module.member.domain.ProfileImageKeyResult
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import java.sql.Timestamp
import java.time.Instant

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
                    memberRepository.createPendingMember(AuthProvider.GOOGLE, tooLongProviderUserId, Instant.now())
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
            val memberId = memberRepository.createPendingMember(AuthProvider.GOOGLE, providerUserId, Instant.now())

            // then
            assertSoftly {
                (memberId != null) shouldBe true
                countMembers(providerUserId) shouldBe 1
                memberColumns().intersect(setOf("name", "age")) shouldBe emptySet()
            }
        }

        test("가입 중 회원을 만들면 마지막 가입 전용 토큰 발급 시각을 함께 저장한다") {
            // given
            val providerUserId = "member-with-registration-token-issued-at"
            providerUserIds.add(providerUserId)
            val issuedAt = Instant.parse("2026-12-10T03:00:00Z")

            // when
            val memberId = checkNotNull(memberRepository.createPendingMember(AuthProvider.GOOGLE, providerUserId, issuedAt))

            // then
            findRegistrationTokenIssuedAt(memberId) shouldBe issuedAt
        }

        test("가입 중 회원이면 마지막 가입 전용 토큰 발급 시각과 수정 시각을 바꾼다") {
            // given
            val memberId = insertMember("member-pending-reissue", "PENDING", issuedAt = Instant.parse("2026-12-09T03:00:00Z"))
            val reissuedAt = Instant.parse("2026-12-10T03:00:00Z")

            // when
            val recorded = memberRepository.recordRegistrationTokenIssuedIfPending(memberId, reissuedAt)

            // then
            assertSoftly {
                recorded shouldBe true
                findRegistrationTokenIssuedAt(memberId) shouldBe reissuedAt
                findUpdatedAt(memberId) shouldBe reissuedAt
            }
        }

        test("발급 시각을 기록하지 않은 가입 중 회원에도 마지막 가입 전용 토큰 발급 시각을 기록한다") {
            // given
            val memberId = insertMember("member-pending-not-recorded", "PENDING", issuedAt = null)
            val issuedAt = Instant.parse("2026-12-10T03:00:00Z")

            // when
            val recorded = memberRepository.recordRegistrationTokenIssuedIfPending(memberId, issuedAt)

            // then
            assertSoftly {
                recorded shouldBe true
                findRegistrationTokenIssuedAt(memberId) shouldBe issuedAt
            }
        }

        test("더 늦은 발급 시각이 이미 기록된 가입 중 회원이면 기록된 시각을 유지하고 true를 반환한다") {
            // given
            // 같은 회원의 로그인 두 건이 겹쳐, 늦게 시작한 요청이 먼저 기록한 상황입니다.
            val laterIssuedAt = Instant.parse("2026-12-10T03:00:05Z")
            val memberId = insertMember("member-pending-out-of-order", "PENDING", issuedAt = laterIssuedAt)
            val earlierIssuedAt = Instant.parse("2026-12-10T03:00:00Z")

            // when
            val recorded = memberRepository.recordRegistrationTokenIssuedIfPending(memberId, earlierIssuedAt)

            // then
            assertSoftly {
                recorded shouldBe true
                findRegistrationTokenIssuedAt(memberId) shouldBe laterIssuedAt
                findUpdatedAt(memberId) shouldBe laterIssuedAt
            }
        }

        test("가입 중이 아니거나 없는 회원이면 마지막 가입 전용 토큰 발급 시각을 바꾸지 않고 false를 반환한다") {
            // given
            val issuedAt = Instant.parse("2026-12-09T03:00:00Z")
            val activeId = insertMember("member-active-reissue", "ACTIVE", issuedAt)
            val withdrawnId = insertMember("member-withdrawn-reissue", "WITHDRAWN", issuedAt)
            val deletedId = insertMember("member-deleted-reissue", "PENDING", issuedAt)
            jdbc.update("DELETE FROM member WHERE id = ?", deletedId)
            val reissuedAt = Instant.parse("2026-12-10T03:00:00Z")

            // when
            val recorded =
                listOf(activeId, withdrawnId, deletedId).map { memberRepository.recordRegistrationTokenIssuedIfPending(it, reissuedAt) }

            // then
            assertSoftly {
                recorded shouldBe listOf(false, false, false)
                findRegistrationTokenIssuedAt(activeId) shouldBe issuedAt
                findRegistrationTokenIssuedAt(withdrawnId) shouldBe issuedAt
            }
        }

        test("프로필 이미지 객체 키는 프로필 이미지를 등록한 가입 완료 회원 것만 돌려주고, 프로필 이미지가 없거나 가입 중·탈퇴 상태이거나 없는 회원은 뺀다") {
            // given
            val withImageId = insertMember("member-profile-image-active", "ACTIVE", null)
            val otherWithImageId = insertMember("member-profile-image-active-other", "ACTIVE", null)
            val noImageId = insertMember("member-profile-image-none", "ACTIVE", null)
            val pendingId = insertMember("member-profile-image-pending", "PENDING", null)
            val withdrawnId = insertMember("member-profile-image-withdrawn", "WITHDRAWN", null)
            listOf(withImageId, otherWithImageId, pendingId, withdrawnId).forEach {
                jdbc.update("UPDATE member SET profile_image_key = ? WHERE id = ?", "profile-images/$it.png", it)
            }
            val missingId = withImageId + 1_000_000

            // when
            val keys =
                memberRepository.findActiveProfileImageKeys(
                    listOf(withImageId, otherWithImageId, noImageId, pendingId, withdrawnId, missingId),
                )

            // then
            keys.sortedBy { it.memberId } shouldBe
                listOf(
                    ProfileImageKeyResult(withImageId, "profile-images/$withImageId.png"),
                    ProfileImageKeyResult(otherWithImageId, "profile-images/$otherWithImageId.png"),
                )
        }

        test("프로필 이미지 객체 키를 찾을 회원 ID 목록이 비어 있으면 빈 목록을 돌려준다") {
            // given
            val memberIds = emptyList<Long>()

            // when
            val keys = memberRepository.findActiveProfileImageKeys(memberIds)

            // then
            keys shouldBe emptyList()
        }
    }

    /** 생성 시각과 수정 시각은 [issuedAt]과 같게 넣고, [issuedAt]이 없으면 고정 시각을 넣습니다. */
    private fun insertMember(
        providerUserId: String,
        status: String,
        issuedAt: Instant?,
    ): Long {
        providerUserIds.add(providerUserId)
        val createdAt = Timestamp.from(issuedAt ?: Instant.parse("2026-12-09T03:00:00Z"))
        return checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO member " +
                    "(social_provider, social_provider_user_id, status, registration_token_issued_at, created_at, updated_at) " +
                    "VALUES ('GOOGLE', ?, ?::member_status, ?::timestamptz, ?, ?) RETURNING id",
                Long::class.java,
                providerUserId,
                status,
                issuedAt?.let(Timestamp::from),
                createdAt,
                createdAt,
            ),
        )
    }

    private fun findRegistrationTokenIssuedAt(memberId: Long): Instant? =
        jdbc.queryForObject("SELECT registration_token_issued_at FROM member WHERE id = ?", Timestamp::class.java, memberId)?.toInstant()

    private fun findUpdatedAt(memberId: Long): Instant? =
        jdbc.queryForObject("SELECT updated_at FROM member WHERE id = ?", Timestamp::class.java, memberId)?.toInstant()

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
