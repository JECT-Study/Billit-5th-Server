package com.ject.module.member.usecase

import com.ject.external.storage.ObjectStorage
import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.auth.domain.AppleRefreshTokenRepository
import com.ject.module.auth.domain.AuthErrorCode
import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.module.auth.usecase.port.AppleAuthorizationPort
import com.ject.module.member.domain.WithdrawalReasonType
import com.ject.module.trip.domain.TripRepository
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.QueryTimeoutException
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.time.Instant
import java.util.UUID

class WithdrawMemberUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var withdrawMemberUseCase: WithdrawMemberUseCase

    @Autowired
    private lateinit var authTokenCreator: AuthTokenCreator

    @Autowired
    private lateinit var appleRefreshTokenRepository: AppleRefreshTokenRepository

    @Autowired
    private lateinit var objectStorage: ObjectStorage

    @MockitoBean
    private lateinit var appleAuthorizationPort: AppleAuthorizationPort

    @MockitoSpyBean
    private lateinit var tripRepository: TripRepository

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()
    private val imageKeys = mutableListOf<String>()
    private var existingWithdrawalReasonIds = emptySet<String>()

    init {
        beforeEach {
            existingWithdrawalReasonIds =
                jdbc.queryForList("SELECT id::text FROM withdrawal_reason", String::class.java).filterNotNull().toSet()
        }

        afterEach {
            newWithdrawalReasons().forEach { jdbc.update("DELETE FROM withdrawal_reason WHERE id = ?::uuid", it["id"]) }
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM manual_exchange_rate WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM apple_refresh_token WHERE member_id = ?", id)
                jdbc.update("DELETE FROM login_history WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
            imageKeys.forEach { objectStorage.delete(it) }
            imageKeys.clear()
        }

        test("탈퇴하면 회원은 탈퇴 상태가 되고 소셜 식별값, 닉네임, 선택 동의 시각, 로그인 세션과 프로필 이미지를 지운다") {
            // given
            val memberId = createMember("GOOGLE")
            val imageKey = putProfileImage(memberId)
            authTokenCreator.createMemberTokens(memberId)
            authTokenCreator.createMemberTokens(memberId)

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            val member =
                jdbc.queryForMap(
                    "SELECT status::text AS status, social_provider_user_id, nickname, marketing_push_agreed_at, " +
                        "marketing_night_push_agreed_at, ocr_agreed_at, profile_image_key, withdrawn_at, updated_at FROM member WHERE id = ?",
                    memberId,
                )
            assertSoftly {
                member["status"] shouldBe "WITHDRAWN"
                member["withdrawn_at"] shouldNotBe null
                member["updated_at"] shouldBe member["withdrawn_at"]
                listOf(
                    "social_provider_user_id",
                    "nickname",
                    "marketing_push_agreed_at",
                    "marketing_night_push_agreed_at",
                    "ocr_agreed_at",
                    "profile_image_key",
                ).associateWith { member[it] } shouldBe
                    mapOf(
                        "social_provider_user_id" to null,
                        "nickname" to null,
                        "marketing_push_agreed_at" to null,
                        "marketing_night_push_agreed_at" to null,
                        "ocr_agreed_at" to null,
                        "profile_image_key" to null,
                    )
                count("SELECT count(*) FROM auth_session WHERE member_id = ?", memberId) shouldBe 0
                objectExists(imageKey) shouldBe false
            }
        }

        test("탈퇴하면 참여 중이거나 나간 여행의 참여 정보를 탈퇴로 바꾸고 여행방 닉네임을 비우며 본인 개인 환율만 지운다") {
            // given
            val memberId = createMember("GOOGLE")
            val otherMemberId = createMember("GOOGLE")
            val tripId = createTrip()
            val myTripMemberId = addTripMember(tripId, memberId, "민지", "ADMIN", "MEMBER")
            val otherTripMemberId = addTripMember(tripId, otherMemberId, "지훈", "MEMBER", "MEMBER")
            val leftTripId = createTrip()
            val leftTripMemberId = addTripMember(leftTripId, memberId, "민지", "MEMBER", "LEFT")
            addManualRate(tripId, myTripMemberId)
            addManualRate(leftTripId, leftTripMemberId)
            addManualRate(tripId, otherTripMemberId)

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            val tripMembers =
                jdbc.queryForList(
                    "SELECT id, member_id, status::text AS status, trip_nickname FROM trip_member WHERE trip_id IN (?, ?)",
                    tripId,
                    leftTripId,
                )
            assertSoftly {
                tripMembers shouldContainExactlyInAnyOrder
                    listOf(
                        mapOf("id" to myTripMemberId, "member_id" to memberId, "status" to "WITHDRAWN", "trip_nickname" to null),
                        mapOf("id" to leftTripMemberId, "member_id" to memberId, "status" to "WITHDRAWN", "trip_nickname" to null),
                        mapOf("id" to otherTripMemberId, "member_id" to otherMemberId, "status" to "MEMBER", "trip_nickname" to "지훈"),
                    )
                jdbc.queryForList(
                    "SELECT created_by_trip_member_id FROM manual_exchange_rate WHERE trip_id IN (?, ?)",
                    Long::class.java,
                    tripId,
                    leftTripId,
                ) shouldBe listOf(otherTripMemberId)
            }
        }

        test("탈퇴 사유를 회원 ID 없이 탈퇴 날짜와 함께 사유마다 저장하고 기타 입력은 기타 사유에만 남긴다") {
            // given
            val memberId = createMember("GOOGLE")
            val otherReasonText = "알림이 너무 많아요 ${UUID.randomUUID()}"

            // when
            withdrawMemberUseCase.withdraw(memberId, setOf(WithdrawalReasonType.NO_FEATURE, WithdrawalReasonType.ETC), otherReasonText)

            // then
            newWithdrawalReasons().map { it - "id" - "withdrawn_on" } shouldContainExactlyInAnyOrder
                listOf(
                    mapOf("reason" to "NO_FEATURE", "other_reason_text" to null),
                    mapOf("reason" to "ETC", "other_reason_text" to otherReasonText),
                )
            val withdrawnOn =
                jdbc.queryForObject(
                    "SELECT (withdrawn_at AT TIME ZONE 'Asia/Seoul')::date FROM member WHERE id = ?",
                    java.sql.Date::class.java,
                    memberId,
                )
            newWithdrawalReasons().map { it["withdrawn_on"] }.distinct() shouldBe listOf(withdrawnOn)
        }

        test("애플로 가입한 회원이 탈퇴하면 커밋한 뒤 애플 연결 해제를 요청하고 성공하면 저장된 토큰을 지운다") {
            // given
            val memberId = createMember("APPLE")
            appleRefreshTokenRepository.save(memberId, "apple-refresh-token")
            var statusWhenRevoked: String? = null
            doAnswer {
                statusWhenRevoked = findStatus(memberId)
                null
            }.`when`(appleAuthorizationPort).revokeRefreshToken("apple-refresh-token")

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            assertSoftly {
                statusWhenRevoked shouldBe "WITHDRAWN"
                count("SELECT count(*) FROM apple_refresh_token WHERE member_id = ?", memberId) shouldBe 0
            }
        }

        test("애플이 연결 해제를 거절해도 탈퇴는 유지하고 저장된 토큰을 남긴다") {
            // given
            val memberId = createMember("APPLE")
            appleRefreshTokenRepository.save(memberId, "apple-refresh-token")
            doThrow(BusinessException(AuthErrorCode.SOCIAL_PROVIDER_UNAVAILABLE))
                .`when`(appleAuthorizationPort)
                .revokeRefreshToken("apple-refresh-token")

            // when
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // then
            assertSoftly {
                findStatus(memberId) shouldBe "WITHDRAWN"
                verify(appleAuthorizationPort).revokeRefreshToken("apple-refresh-token")
                count("SELECT count(*) FROM apple_refresh_token WHERE member_id = ?", memberId) shouldBe 1
            }
        }

        test("탈퇴 처리 중 실패하면 모든 변경을 롤백하고 애플 연결 해제와 프로필 이미지 삭제를 하지 않는다") {
            // given
            val memberId = createMember("APPLE")
            appleRefreshTokenRepository.save(memberId, "apple-refresh-token")
            val imageKey = putProfileImage(memberId)
            authTokenCreator.createMemberTokens(memberId)
            doThrow(QueryTimeoutException("참여 정보 변경 실패")).`when`(tripRepository).withdrawMember(anyLong(), anyInstant())

            // when
            shouldThrow<QueryTimeoutException> {
                withdrawMemberUseCase.withdraw(memberId, setOf(WithdrawalReasonType.NO_CURRENCY), null)
            }

            // then
            assertSoftly {
                findStatus(memberId) shouldBe "ACTIVE"
                count("SELECT count(*) FROM auth_session WHERE member_id = ?", memberId) shouldBe 1
                newWithdrawalReasons() shouldBe emptyList()
                verifyNoInteractions(appleAuthorizationPort)
                objectExists(imageKey) shouldBe true
            }
        }

        test("이미 탈퇴한 회원이 다시 요청하면 401로 거절하고 탈퇴 사유를 저장하지 않는다") {
            // given
            val memberId = createMember("GOOGLE")
            withdrawMemberUseCase.withdraw(memberId, emptySet(), null)

            // when
            val exception =
                shouldThrow<BusinessException> {
                    withdrawMemberUseCase.withdraw(memberId, setOf(WithdrawalReasonType.NO_CURRENCY), null)
                }

            // then
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
                newWithdrawalReasons() shouldBe emptyList()
            }
        }
    }

    private fun anyInstant(): Instant = org.mockito.ArgumentMatchers.any(Instant::class.java) ?: Instant.EPOCH

    private fun createMember(socialProvider: String): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, social_provider_user_id, nickname, marketing_push_agreed_at, " +
                        "marketing_night_push_agreed_at, ocr_agreed_at, status, created_at, updated_at) " +
                        "VALUES (?::auth_provider, ?, '여행하는고래', now(), now(), now(), 'ACTIVE', now(), now()) RETURNING id",
                    Long::class.java,
                    socialProvider,
                    UUID.randomUUID().toString(),
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun putProfileImage(memberId: Long): String {
        val key = "profile-images/$memberId/${UUID.randomUUID()}.png"
        objectStorage.put(key, byteArrayOf(1, 2, 3), "image/png")
        imageKeys.add(key)
        jdbc.update("UPDATE member SET profile_image_key = ? WHERE id = ?", key, memberId)
        return key
    }

    private fun objectExists(key: String): Boolean = runCatching { objectStorage.head(key) }.isSuccess

    private fun createTrip(): Long {
        val key = UUID.randomUUID()
        val tripId =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 4, 'CONFIRMED', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    key.toString().replace("-", "").take(20),
                    key,
                ),
            )
        tripIds.add(tripId)
        return tripId
    }

    private fun addTripMember(
        tripId: Long,
        memberId: Long,
        tripNickname: String,
        role: String,
        status: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?::trip_member_role, ?::trip_member_status, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                memberId,
                tripNickname,
                role,
                status,
            ),
        )

    private fun addManualRate(
        tripId: Long,
        tripMemberId: Long,
    ) {
        jdbc.update(
            "INSERT INTO manual_exchange_rate (trip_id, currency, rate, exchange_date, exchange_method, created_by_trip_member_id, " +
                "created_at, updated_at) VALUES (?, 'USD', 1400, '2026-11-01', 'CASH'::exchange_method, ?, now(), now())",
            tripId,
            tripMemberId,
        )
    }

    private fun findStatus(memberId: Long): String? =
        jdbc.queryForObject("SELECT status::text FROM member WHERE id = ?", String::class.java, memberId)

    private fun count(
        sql: String,
        id: Long,
    ): Long = checkNotNull(jdbc.queryForObject(sql, Long::class.java, id))

    /** 이 테스트에서 새로 저장한 탈퇴 사유입니다. ID가 무작위라 테스트 전에 있던 ID를 빼서 찾습니다. */
    private fun newWithdrawalReasons(): List<Map<String, Any?>> =
        jdbc
            .queryForList("SELECT id::text AS id, reason::text AS reason, other_reason_text, withdrawn_on FROM withdrawal_reason")
            .filterNot { it["id"] in existingWithdrawalReasonIds }
}
