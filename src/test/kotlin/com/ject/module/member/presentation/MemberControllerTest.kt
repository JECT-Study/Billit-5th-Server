package com.ject.module.member.presentation

import com.ject.external.storage.ObjectStorage
import com.ject.external.storage.ObjectStorageException
import com.ject.external.storage.ObjectStorageFailureReason
import com.ject.module.auth.implement.AuthTokenCreator
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotBeBlank
import io.kotest.matchers.string.shouldStartWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.env.Environment
import org.springframework.security.oauth2.jwt.JwtDecoder
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.util.UUID

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MemberControllerTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var environment: Environment

    @Autowired
    private lateinit var jsonMapper: JsonMapper

    @Autowired
    private lateinit var authTokenCreator: AuthTokenCreator

    @Autowired
    @Qualifier("memberJwtDecoder")
    private lateinit var memberJwtDecoder: JwtDecoder

    @Autowired
    private lateinit var objectStorage: ObjectStorage

    private val httpClient = HttpClient.newHttpClient()
    private val memberIds = mutableListOf<Long>()
    private var existingWithdrawalReasonIds = emptySet<String>()

    init {
        beforeEach {
            existingWithdrawalReasonIds =
                jdbc.queryForList("SELECT id::text FROM withdrawal_reason", String::class.java).filterNotNull().toSet()
        }

        beforeEach {
            // 가입 완료는 만 18세 이상 확인 약관이 있어야 하며, 가입 정보 조회에는 나오지 않는 약관이다.
            createPolicy("AGE", "v1", isRequired = false, effectiveAt = "now() - interval '1 day'")
        }

        afterEach {
            newWithdrawalReasons().forEach { jdbc.update("DELETE FROM withdrawal_reason WHERE id = ?::uuid", it["id"]) }
            memberIds
                .flatMap { jdbc.queryForList("SELECT profile_image_key FROM member WHERE id = ?", String::class.java, it) }
                .filterNotNull()
                .forEach { objectStorage.delete(it) }
            memberIds.forEach { id ->
                jdbc.update("DELETE FROM login_history WHERE member_id = ?", id)
                jdbc.update("DELETE FROM auth_session WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member_consent WHERE member_id = ?", id)
                jdbc.update("DELETE FROM member WHERE id = ?", id)
            }
            memberIds.clear()
            jdbc.update("DELETE FROM policy")
        }

        context("GET /api/v1/me/registration") {
            test("가입 중 회원은 200과 가입 상태, 시행 중인 가입 약관의 현재 버전을 받고 개인정보, 마케팅, 만 18세 확인 약관은 받지 않는다") {
                // given
                val memberId = createMember("PENDING")
                createPolicy("TERMS", "v1", isRequired = true, effectiveAt = "now() - interval '2 days'")
                val termsId = createPolicy("TERMS", "v2", isRequired = true, effectiveAt = "now() - interval '1 day'")
                createPolicy("TERMS", "v3", isRequired = true, effectiveAt = "now() + interval '1 day'")
                val ocrId = createPolicy("OCR", "v1", isRequired = false, effectiveAt = "now() - interval '1 day'")
                createPolicy("PRIVACY", "v1", isRequired = true, effectiveAt = "now() - interval '1 day'")
                createPolicy("MARKETING", "v1", isRequired = false, effectiveAt = "now() - interval '1 day'")

                // when
                val response = get(REGISTRATION_PATH, authTokenCreator.createRegistrationToken(memberId, Instant.now()))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                mapOf(
                                    "status" to "SIGNING_UP",
                                    "terms" to
                                        listOf(
                                            mapOf(
                                                "termsId" to termsId.toString(),
                                                "title" to "TERMS v2",
                                                "isRequired" to true,
                                                "contentUrl" to "https://terms.billit.test/terms/terms/v2",
                                            ),
                                            mapOf(
                                                "termsId" to ocrId.toString(),
                                                "title" to "OCR v1",
                                                "isRequired" to false,
                                                "contentUrl" to "https://terms.billit.test/terms/ocr/v1",
                                            ),
                                        ),
                                ),
                        )
                }
            }

            test("가입을 마친 회원의 가입 전용 토큰이면 403 COMMON_FORBIDDEN을 반환한다") {
                // given
                val memberId = createMember("ACTIVE")

                // when
                val response = get(REGISTRATION_PATH, authTokenCreator.createRegistrationToken(memberId, Instant.now()))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 403
                    body(response)["code"] shouldBe "COMMON_FORBIDDEN"
                }
            }

            test("가입 전용 토큰의 회원이 없으면 401 COMMON_UNAUTHORIZED를 반환한다") {
                // given
                val memberId = createMember("PENDING")
                val registrationToken = authTokenCreator.createRegistrationToken(memberId, Instant.now())
                jdbc.update("DELETE FROM member WHERE id = ?", memberId)

                // when
                val response = get(REGISTRATION_PATH, registrationToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 401
                    body(response)["code"] shouldBe "COMMON_UNAUTHORIZED"
                }
            }
        }

        context("GET /api/v1/me") {
            test("가입을 마친 회원의 Access Token이면 200과 회원 ID, 닉네임, 프로필 이미지, 소셜 제공자를 반환한다") {
                // given
                val nickname = "여행하는고래"
                val memberId = createMember("ACTIVE", nickname = nickname)
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = get(MY_PROFILE_PATH, accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf(
                            "data" to
                                mapOf(
                                    "memberId" to memberId.toString(),
                                    "nickname" to nickname,
                                    "profileImageUrl" to null,
                                    "socialProvider" to "GOOGLE",
                                ),
                        )
                }
            }

            test("프로필 이미지를 등록한 회원은 그 이미지를 열 수 있는 주소를 받는다") {
                // given
                val memberId = createMember("ACTIVE", nickname = "여행하는고래")
                val key = "profile-images/$memberId/${UUID.randomUUID()}.png"
                objectStorage.put(key, PNG, "image/png")
                jdbc.update("UPDATE member SET profile_image_key = ? WHERE id = ?", key, memberId)

                // when
                val response = get(MY_PROFILE_PATH, authTokenCreator.createMemberTokens(memberId).accessToken)

                // then
                val profileImageUrl = (body(response)["data"] as Map<*, *>)["profileImageUrl"]
                assertSoftly {
                    response.statusCode() shouldBe 200
                    profileImageUrl shouldNotBe null
                    download(profileImageUrl as String) shouldBe PNG.toList()
                }
            }

            test("유효한 Access Token이어도 회원이 가입 완료 상태가 아니면 401 COMMON_UNAUTHORIZED를 반환한다") {
                // given
                val memberId = createMember("ACTIVE", nickname = "여행하는고래")
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken
                jdbc.update("UPDATE member SET status = 'WITHDRAWN'::member_status WHERE id = ?", memberId)

                // when
                val response = get(MY_PROFILE_PATH, accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 401
                    body(response)["code"] shouldBe "COMMON_UNAUTHORIZED"
                }
            }

            test("가입 전용 토큰이면 401 COMMON_UNAUTHORIZED를 반환한다") {
                // given
                val registrationToken = authTokenCreator.createRegistrationToken(createMember("PENDING"), Instant.now())

                // when
                val response = get(MY_PROFILE_PATH, registrationToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 401
                    body(response)["code"] shouldBe "COMMON_UNAUTHORIZED"
                }
            }
        }

        context("PUT /api/v1/me/profile-image") {
            test("가입을 마친 회원이 이미지를 올리면 200과 열 수 있는 새 이미지 주소를 받고, 이전 이미지는 저장소에서 지워진다") {
                // given
                val memberId = createMember("ACTIVE", nickname = "여행하는고래")
                val previousKey = "profile-images/$memberId/${UUID.randomUUID()}.png"
                objectStorage.put(previousKey, PNG, "image/png")
                jdbc.update("UPDATE member SET profile_image_key = ? WHERE id = ?", previousKey, memberId)

                // when
                val response = putProfileImage(authTokenCreator.createMemberTokens(memberId).accessToken, JPEG, "image/jpeg")

                // then
                val profileImageUrl = (body(response)["data"] as Map<*, *>)["profileImageUrl"] as String
                val savedKey = findProfileImageKey(memberId).shouldNotBeNull()
                val previousObjectLookup = shouldThrow<ObjectStorageException> { objectStorage.head(previousKey) }
                assertSoftly {
                    response.statusCode() shouldBe 200
                    download(profileImageUrl) shouldBe JPEG.toList()
                    savedKey shouldStartWith "profile-images/$memberId/"
                    savedKey shouldEndWith ".jpg"
                    previousObjectLookup.reason shouldBe ObjectStorageFailureReason.NOT_FOUND
                }
            }

            test("요청한 Content-Type과 관계없이 파일 내용이 PNG나 WebP이고 5MB 이하이면 그 형식으로 받는다") {
                // given
                val memberId = createMember("ACTIVE", nickname = "여행하는고래")
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken
                val maxSizePng = PNG + ByteArray(5 * 1024 * 1024 - PNG.size)

                // when
                val webpResponse = putProfileImage(accessToken, WEBP, "application/octet-stream")
                val webpKey = findProfileImageKey(memberId)
                val pngResponse = putProfileImage(accessToken, maxSizePng, "image/jpeg")
                val pngKey = findProfileImageKey(memberId)

                // then
                assertSoftly {
                    webpResponse.statusCode() shouldBe 200
                    webpKey.shouldNotBeNull() shouldEndWith ".webp"
                    pngResponse.statusCode() shouldBe 200
                    pngKey.shouldNotBeNull() shouldEndWith ".png"
                }
            }

            test("이미지가 없거나 비어 있으면 400, 5MB를 넘으면 413, 실제 형식이 다르면 415를 받고 이전 이미지는 그대로다") {
                // given
                val memberId = createMember("ACTIVE", nickname = "여행하는고래")
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken
                val previousKey = "profile-images/$memberId/${UUID.randomUUID()}.png"
                objectStorage.put(previousKey, PNG, "image/png")
                jdbc.update("UPDATE member SET profile_image_key = ? WHERE id = ?", previousKey, memberId)

                // when
                val missing = putProfileImage(accessToken, null, null)
                val empty = putProfileImage(accessToken, ByteArray(0), "image/png")
                val tooLarge = putProfileImage(accessToken, PNG + ByteArray(5 * 1024 * 1024 - PNG.size + 1), "image/png")
                val unsupported = putProfileImage(accessToken, "not an image".toByteArray(), "image/png")

                // then
                assertSoftly {
                    listOf(missing, empty).map { it.statusCode() to body(it)["code"] } shouldBe
                        listOf(400 to "COMMON_INVALID_REQUEST", 400 to "COMMON_INVALID_REQUEST")
                    tooLarge.statusCode() shouldBe 413
                    body(tooLarge) shouldBe
                        mapOf("code" to "USER_PROFILE_IMAGE_TOO_LARGE", "message" to "5MB 이하의 이미지를 선택해주세요.", "errors" to null)
                    unsupported.statusCode() shouldBe 415
                    body(unsupported) shouldBe
                        mapOf(
                            "code" to "USER_PROFILE_IMAGE_UNSUPPORTED",
                            "message" to "JPG, PNG, WEBP 형식의 이미지를 선택해주세요.",
                            "errors" to null,
                        )
                    findProfileImageKey(memberId) shouldBe previousKey
                    objectStorage.head(previousKey).contentLength shouldBe PNG.size.toLong()
                }
            }
        }

        context("POST /api/v1/me/registration") {
            test("필수 약관에 동의한 가입 완료 요청은 200과 회원용 Access Token, Refresh Token만 반환한다") {
                // given
                val memberId = createMember("PENDING")
                val termsId = createPolicy("TERMS", "v1", isRequired = true, effectiveAt = "now() - interval '1 day'")
                val requestBody =
                    """
                    {
                      "agreements": [{"termsId": "$termsId", "isAgreed": true}],
                      "platform": "IOS",
                      "appVersion": "1.0.0",
                      "isAgeEligible": true
                    }
                    """.trimIndent()

                // when
                val response = post(REGISTRATION_PATH, requestBody, authTokenCreator.createRegistrationToken(memberId, Instant.now()))

                // then
                val data = body(response)["data"] as Map<*, *>
                assertSoftly {
                    response.statusCode() shouldBe 200
                    data.keys shouldBe setOf("accessToken", "refreshToken")
                    memberJwtDecoder.decode(data["accessToken"] as String).subject shouldBe memberId.toString()
                    (data["refreshToken"] as String).shouldNotBeBlank()
                    findStatus(memberId) shouldBe "ACTIVE"
                }
            }

            test("필수 약관에 동의하지 않으면 400 USER_REQUIRED_AGREEMENT_MISSING을 반환한다") {
                // given
                val memberId = createMember("PENDING")
                val termsId = createPolicy("TERMS", "v1", isRequired = true, effectiveAt = "now() - interval '1 day'")
                val requestBody =
                    """{"agreements":[{"termsId":"$termsId","isAgreed":false}],"platform":"ANDROID","appVersion":"1.0.0","isAgeEligible":true}"""

                // when
                val response = post(REGISTRATION_PATH, requestBody, authTokenCreator.createRegistrationToken(memberId, Instant.now()))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 400
                    body(response) shouldBe
                        mapOf("code" to "USER_REQUIRED_AGREEMENT_MISSING", "message" to "필수 약관에 동의해주세요.", "errors" to null)
                    findStatus(memberId) shouldBe "PENDING"
                }
            }

            test("닉네임 없이 보내도 200으로 가입을 완료한다") {
                // given
                val memberId = createMember("PENDING")
                val requestBody = """{"agreements":[],"platform":"ANDROID","appVersion":"1.0.0","isAgeEligible":true}"""

                // when
                val response = post(REGISTRATION_PATH, requestBody, authTokenCreator.createRegistrationToken(memberId, Instant.now()))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    findStatus(memberId) shouldBe "ACTIVE"
                }
            }

            test("형식이 틀린 가입 완료 요청은 400 COMMON_INVALID_REQUEST를 반환하고 회원은 가입 중으로 남는다") {
                // given
                val memberId = createMember("PENDING")
                val registrationToken = authTokenCreator.createRegistrationToken(memberId, Instant.now())
                val requestBodies =
                    mapOf(
                        "가입 때 받지 않는 닉네임" to
                            """{"nickname":"빌릿","agreements":[],"platform":"IOS","appVersion":"1.0.0","isAgeEligible":true}""",
                        "약관 동의 목록 누락" to """{"platform":"IOS","appVersion":"1.0.0","isAgeEligible":true}""",
                        "동의 기기 누락" to """{"agreements":[],"appVersion":"1.0.0","isAgeEligible":true}""",
                        "허용하지 않는 동의 기기" to
                            """{"agreements":[],"platform":"WEB","appVersion":"1.0.0","isAgeEligible":true}""",
                        "동의 여부 누락" to
                            """{"agreements":[{"termsId":"1"}],"platform":"IOS","appVersion":"1.0.0","isAgeEligible":true}""",
                        "숫자가 아닌 약관 식별자" to
                            """{"agreements":[{"termsId":"terms","isAgreed":true}],"platform":"IOS","appVersion":"1.0.0","isAgeEligible":true}""",
                        "가입 때 받지 않는 설문 응답" to
                            """{"agreements":[],"platform":"IOS","appVersion":"1.0.0","isAgeEligible":true,"survey":{"isTripOrganizer":true}}""",
                        "약관 동의 목록에 null" to
                            """{"agreements":[null],"platform":"IOS","appVersion":"1.0.0","isAgeEligible":true}""",
                        "앱 버전 누락" to
                            """{"agreements":[],"platform":"IOS","isAgeEligible":true}""",
                        "공백뿐인 앱 버전" to
                            """{"agreements":[],"platform":"IOS","appVersion":" ","isAgeEligible":true}""",
                        "앱 버전 21자" to
                            """{"agreements":[],"platform":"IOS","appVersion":"${"1".repeat(
                                21,
                            )}","isAgeEligible":true}""",
                        "만 18세 이상 확인 누락" to
                            """{"agreements":[],"platform":"IOS","appVersion":"1.0.0"}""",
                        "만 18세 미만" to
                            """{"agreements":[],"platform":"IOS","appVersion":"1.0.0","isAgeEligible":false}""",
                        "명세에 없는 필드" to
                            """{"agreements":[],"platform":"IOS","appVersion":"1.0.0","isAgeEligible":true,"name":"김빌릿"}""",
                    )

                // when
                val responses = requestBodies.mapValues { post(REGISTRATION_PATH, it.value, registrationToken) }

                // then
                assertSoftly {
                    responses.mapValues { it.value.statusCode() } shouldBe requestBodies.mapValues { 400 }
                    responses.mapValues { body(it.value)["code"] } shouldBe requestBodies.mapValues { "COMMON_INVALID_REQUEST" }
                    findStatus(memberId) shouldBe "PENDING"
                }
            }
        }

        context("GET, PATCH /api/v1/me/optional-consents") {
            test("동의 이력이 없는 회원은 선택 동의 세 항목이 모두 false다") {
                // given
                val memberId = createMember("ACTIVE", "민지")

                // when
                val response = get(OPTIONAL_CONSENTS_PATH, accessToken(memberId))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe mapOf("data" to optionalConsents(overseas = false, usage = false, error = false))
                }
            }

            test("항목을 동의로 바꾸면 설정 경로의 동의 이력을 남기고 국외 이전 동의는 회원의 동의 시각도 채운다") {
                // given
                val memberId = createMember("ACTIVE", "민지")
                val ocrId = createPolicy("OCR", "v1", isRequired = false, effectiveAt = "now() - interval '1 day'")
                val usageId = createPolicy("USAGE_ANALYTICS", "v1", isRequired = false, effectiveAt = "now() - interval '1 day'")

                // when
                val response =
                    patch(
                        OPTIONAL_CONSENTS_PATH,
                        """{"isOverseasTransferAgreed":true,"isUsageAnalyticsAgreed":true,"platform":"ANDROID","appVersion":"1.0.0"}""",
                        accessToken(memberId),
                    )

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe mapOf("data" to optionalConsents(overseas = true, usage = true, error = false))
                    consents(memberId) shouldContainExactlyInAnyOrder
                        listOf(
                            listOf(ocrId, true, "SETTINGS", "ANDROID", "1.0.0"),
                            listOf(usageId, true, "SETTINGS", "ANDROID", "1.0.0"),
                        )
                    findOcrAgreedAt(memberId).shouldNotBeNull()
                }
            }

            test("현재 값과 같은 값을 보내면 동의 이력을 추가하지 않고, 국외 이전 동의를 철회하면 이력을 추가하고 동의 시각을 비운다") {
                // given
                val memberId = createMember("ACTIVE", "민지")
                val ocrId = createPolicy("OCR", "v1", isRequired = false, effectiveAt = "now() - interval '1 day'")
                val token = accessToken(memberId)
                val agree = """{"isOverseasTransferAgreed":true,"platform":"IOS","appVersion":"1.0.0"}"""
                val revoke = """{"isOverseasTransferAgreed":false,"platform":"IOS","appVersion":"1.0.1"}"""
                patch(OPTIONAL_CONSENTS_PATH, agree, token)

                // when
                val sameValue = patch(OPTIONAL_CONSENTS_PATH, agree, token)
                val rowsAfterSameValue = consents(memberId).size
                val revoked = patch(OPTIONAL_CONSENTS_PATH, revoke, token)
                val current = get(OPTIONAL_CONSENTS_PATH, token)

                // then
                assertSoftly {
                    sameValue.statusCode() shouldBe 200
                    rowsAfterSameValue shouldBe 1
                    revoked.statusCode() shouldBe 200
                    consents(memberId) shouldContainExactlyInAnyOrder
                        listOf(
                            listOf(ocrId, true, "SETTINGS", "IOS", "1.0.0"),
                            listOf(ocrId, false, "SETTINGS", "IOS", "1.0.1"),
                        )
                    findOcrAgreedAt(memberId).shouldBeNull()
                    body(current) shouldBe mapOf("data" to optionalConsents(overseas = false, usage = false, error = false))
                }
            }

            test("모든 항목을 생략하면 기기 정보 없이도 200으로 현재 값을 반환하고 아무것도 바꾸지 않는다") {
                // given
                val memberId = createMember("ACTIVE", "민지")

                // when
                val response = patch(OPTIONAL_CONSENTS_PATH, "{}", accessToken(memberId))

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe mapOf("data" to optionalConsents(overseas = false, usage = false, error = false))
                    consents(memberId) shouldBe emptyList()
                }
            }

            test("올바르지 않은 변경 요청은 400 COMMON_INVALID_REQUEST로 거절하고 아무것도 바꾸지 않는다") {
                // given
                val memberId = createMember("ACTIVE", "민지")
                createPolicy("OCR", "v1", isRequired = false, effectiveAt = "now() - interval '1 day'")
                val token = accessToken(memberId)
                val invalidBodies =
                    mapOf(
                        "기기 정보 누락" to """{"isOverseasTransferAgreed":true}""",
                        "앱 버전 누락" to """{"isOverseasTransferAgreed":true,"platform":"IOS"}""",
                        "앱 버전 공백" to """{"isOverseasTransferAgreed":true,"platform":"IOS","appVersion":" "}""",
                        "앱 버전 21자" to """{"isOverseasTransferAgreed":true,"platform":"IOS","appVersion":"${"1".repeat(21)}"}""",
                        "동의 항목 null" to """{"isOverseasTransferAgreed":null,"platform":"IOS","appVersion":"1.0.0"}""",
                        "Boolean이 아닌 값" to """{"isOverseasTransferAgreed":"yes","platform":"IOS","appVersion":"1.0.0"}""",
                        "마케팅 동의" to """{"isMarketingAgreed":true,"platform":"IOS","appVersion":"1.0.0"}""",
                    )

                // when
                val responses = invalidBodies.mapValues { patch(OPTIONAL_CONSENTS_PATH, it.value, token) }

                // then
                assertSoftly {
                    responses.forEach { (name, response) ->
                        withClue(name) {
                            response.statusCode() shouldBe 400
                            body(response)["code"] shouldBe "COMMON_INVALID_REQUEST"
                        }
                    }
                    consents(memberId) shouldBe emptyList()
                    findOcrAgreedAt(memberId).shouldBeNull()
                }
            }

            test("바꾸려는 항목의 현재 약관이 없으면 500으로 응답하고 다른 항목의 변경까지 롤백한다") {
                // given
                val memberId = createMember("ACTIVE", "민지")
                createPolicy("OCR", "v1", isRequired = false, effectiveAt = "now() - interval '1 day'")

                // when
                val response =
                    patch(
                        OPTIONAL_CONSENTS_PATH,
                        """{"isOverseasTransferAgreed":true,"isUsageAnalyticsAgreed":true,"platform":"IOS","appVersion":"1.0.0"}""",
                        accessToken(memberId),
                    )

                // then
                assertSoftly {
                    response.statusCode() shouldBe 500
                    consents(memberId) shouldBe emptyList()
                    findOcrAgreedAt(memberId).shouldBeNull()
                }
            }

            test("탈퇴한 회원의 토큰으로 변경하면 401을 반환하고 동의 이력을 추가하지 않는다") {
                // given
                val memberId = createMember("WITHDRAWN")
                createPolicy("OCR", "v1", isRequired = false, effectiveAt = "now() - interval '1 day'")

                // when
                val response =
                    patch(
                        OPTIONAL_CONSENTS_PATH,
                        """{"isOverseasTransferAgreed":true,"platform":"IOS","appVersion":"1.0.0"}""",
                        accessToken(memberId),
                    )

                // then
                assertSoftly {
                    response.statusCode() shouldBe 401
                    consents(memberId) shouldBe emptyList()
                }
            }
        }

        context("GET /api/v1/me/withdrawal-preview") {
            test("가입을 마친 회원의 Access Token이면 200과 미완료 송금 관계가 있는 여행, 직접 만든 여행 목록을 반환한다") {
                // given
                val memberId = createMember("ACTIVE", nickname = "여행하는고래")
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = get(WITHDRAWAL_PREVIEW_PATH, accessToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 200
                    body(response) shouldBe
                        mapOf("data" to mapOf("incompleteTrips" to emptyList<Any>(), "affectedCreatedTripIds" to emptyList<Any>()))
                }
            }
        }

        context("POST /api/v1/me/withdrawal") {
            test("가입을 마친 회원이 탈퇴하면 204를 반환하고 같은 Access Token의 이후 요청은 401 COMMON_UNAUTHORIZED로 거절한다") {
                // given
                val memberId = createMember("ACTIVE", nickname = "여행하는고래")
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken

                // when
                val response = post(WITHDRAWAL_PATH, """{"reasons":[]}""", accessToken)

                // then
                val afterWithdrawal = get(MY_PROFILE_PATH, accessToken)
                assertSoftly {
                    response.statusCode() shouldBe 204
                    response.body() shouldBe ""
                    findStatus(memberId) shouldBe "WITHDRAWN"
                    afterWithdrawal.statusCode() shouldBe 401
                    body(afterWithdrawal)["code"] shouldBe "COMMON_UNAUTHORIZED"
                }
            }

            test("기타 사유와 함께 보낸 100자 기타 입력은 204로 저장한다") {
                // given
                val memberId = createMember("ACTIVE", nickname = "여행하는고래")
                val otherReasonText = "가".repeat(100)

                // when
                val response =
                    post(
                        WITHDRAWAL_PATH,
                        """{"reasons":["SETTLEMENT_DONE","ETC"],"otherReasonText":"$otherReasonText"}""",
                        authTokenCreator.createMemberTokens(memberId).accessToken,
                    )

                // then
                assertSoftly {
                    response.statusCode() shouldBe 204
                    newWithdrawalReasons().map { it - "id" - "withdrawn_on" } shouldContainExactlyInAnyOrder
                        listOf(
                            mapOf("reason" to "SETTLEMENT_DONE", "other_reason_text" to null),
                            mapOf("reason" to "ETC", "other_reason_text" to otherReasonText),
                        )
                }
            }

            test("형식이 틀린 탈퇴 요청은 400 COMMON_INVALID_REQUEST를 반환하고 회원은 가입 완료 상태로 남는다") {
                // given
                val memberId = createMember("ACTIVE", nickname = "여행하는고래")
                val accessToken = authTokenCreator.createMemberTokens(memberId).accessToken
                val requestBodies =
                    mapOf(
                        "빈 본문" to "",
                        "사유 목록 누락" to "{}",
                        "사유 목록 null" to """{"reasons":null}""",
                        "사유 목록에 null" to """{"reasons":[null]}""",
                        "정의하지 않은 사유" to """{"reasons":["TOO_EXPENSIVE"]}""",
                        "같은 사유 두 번" to """{"reasons":["NO_FEATURE","NO_FEATURE"]}""",
                        "기타 없이 보낸 기타 입력" to """{"reasons":["NO_FEATURE"],"otherReasonText":"불편해요"}""",
                        "기타 입력 101자" to """{"reasons":["ETC"],"otherReasonText":"${"가".repeat(101)}"}""",
                        "빈 기타 입력" to """{"reasons":["ETC"],"otherReasonText":""}""",
                        "명세에 없는 필드" to """{"reasons":[],"agreed":true}""",
                    )

                // when
                val responses = requestBodies.mapValues { post(WITHDRAWAL_PATH, it.value, accessToken) }

                // then
                assertSoftly {
                    responses.mapValues { it.value.statusCode() } shouldBe requestBodies.mapValues { 400 }
                    responses.mapValues { body(it.value)["code"] } shouldBe requestBodies.mapValues { "COMMON_INVALID_REQUEST" }
                    findStatus(memberId) shouldBe "ACTIVE"
                }
            }

            test("가입 전용 토큰이면 401 COMMON_UNAUTHORIZED를 반환한다") {
                // given
                val registrationToken = authTokenCreator.createRegistrationToken(createMember("PENDING"), Instant.now())

                // when
                val response = post(WITHDRAWAL_PATH, """{"reasons":[]}""", registrationToken)

                // then
                assertSoftly {
                    response.statusCode() shouldBe 401
                    body(response)["code"] shouldBe "COMMON_UNAUTHORIZED"
                }
            }
        }
    }

    private fun createMember(
        status: String,
        nickname: String? = null,
    ): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, nickname, status, created_at, updated_at) " +
                        "VALUES ('GOOGLE', ?, ?::member_status, now(), now()) RETURNING id",
                    Long::class.java,
                    nickname,
                    status,
                ),
            )
        memberIds.add(id)
        return id
    }

    /** [effectiveAt]은 시행 시각을 구하는 SQL 식입니다. */
    private fun createPolicy(
        type: String,
        version: String,
        isRequired: Boolean,
        effectiveAt: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO policy (type, version, title, content, is_required, effective_at, created_at) " +
                    "VALUES (?::policy_type, ?, ?, '약관 전문', ?, $effectiveAt, now()) RETURNING id",
                Long::class.java,
                type,
                version,
                "$type $version",
                isRequired,
            ),
        )

    private fun findStatus(memberId: Long): String? =
        jdbc.queryForObject("SELECT status::text FROM member WHERE id = ?", String::class.java, memberId)

    private fun findProfileImageKey(memberId: Long): String? =
        jdbc.queryForObject("SELECT profile_image_key FROM member WHERE id = ?", String::class.java, memberId)

    /** [image]가 `null`이면 image 파트를 보내지 않습니다. */
    private fun putProfileImage(
        token: String,
        image: ByteArray?,
        imageType: String?,
    ): HttpResponse<String> {
        val boundary = "profile-${UUID.randomUUID()}"
        val body = ByteArrayOutputStream()
        if (image != null) {
            body.write(
                "--$boundary\r\nContent-Disposition: form-data; name=\"image\"; filename=\"profile\"\r\nContent-Type: $imageType\r\n\r\n"
                    .toByteArray(),
            )
            body.write(image)
            body.write("\r\n".toByteArray())
        }
        body.write("--$boundary--\r\n".toByteArray())
        return httpClient.send(
            request(PROFILE_IMAGE_PATH, token)
                .header("Content-Type", "multipart/form-data; boundary=$boundary")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
    }

    private fun download(url: String): List<Byte> =
        httpClient.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray()).body().toList()

    private fun get(
        path: String,
        token: String,
    ): HttpResponse<String> = httpClient.send(request(path, token).GET().build(), HttpResponse.BodyHandlers.ofString())

    private fun post(
        path: String,
        requestBody: String,
        token: String,
    ): HttpResponse<String> =
        httpClient.send(
            request(path, token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    private fun patch(
        path: String,
        requestBody: String,
        token: String,
    ): HttpResponse<String> =
        httpClient.send(
            request(path, token)
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(requestBody))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    private fun accessToken(memberId: Long): String = authTokenCreator.createMemberTokens(memberId).accessToken

    private fun optionalConsents(
        overseas: Boolean,
        usage: Boolean,
        error: Boolean,
    ): Map<String, Boolean> =
        mapOf("isOverseasTransferAgreed" to overseas, "isUsageAnalyticsAgreed" to usage, "isErrorAnalyticsAgreed" to error)

    /** 회원의 동의 이력을 약관 ID, 동의 여부, 경로, 기기와 앱 버전으로 읽습니다. */
    private fun consents(memberId: Long): List<List<Any?>> =
        jdbc
            .queryForList(
                "SELECT policy_id, agreed, source::text AS source, platform::text AS platform, app_version " +
                    "FROM member_consent WHERE member_id = ?",
                memberId,
            ).map { listOf(it["policy_id"], it["agreed"], it["source"], it["platform"], it["app_version"]) }

    private fun findOcrAgreedAt(memberId: Long): Any? =
        jdbc.queryForObject("SELECT ocr_agreed_at FROM member WHERE id = ?", Any::class.java, memberId)

    private fun request(
        path: String,
        token: String,
    ): HttpRequest.Builder =
        HttpRequest
            .newBuilder(URI.create("http://localhost:${environment.getRequiredProperty("local.server.port")}$path"))
            .header("Authorization", "Bearer $token")

    private fun body(response: HttpResponse<String>): Map<*, *> = jsonMapper.readValue(response.body(), Map::class.java)

    companion object {
        private const val REGISTRATION_PATH = "/api/v1/me/registration"
        private const val MY_PROFILE_PATH = "/api/v1/me"
        private const val WITHDRAWAL_PREVIEW_PATH = "/api/v1/me/withdrawal-preview"
        private const val WITHDRAWAL_PATH = "/api/v1/me/withdrawal"
        private const val PROFILE_IMAGE_PATH = "/api/v1/me/profile-image"
        private const val OPTIONAL_CONSENTS_PATH = "/api/v1/me/optional-consents"
        private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(16)
        private val PNG = byteArrayOf(0x89.toByte()) + "PNG\r\n\u001A\n".toByteArray() + ByteArray(16)
        private val WEBP = "RIFF".toByteArray() + ByteArray(4) + "WEBP".toByteArray() + ByteArray(16)
    }

    /** 이 테스트에서 새로 저장한 탈퇴 사유입니다. ID가 무작위라 테스트 전에 있던 ID를 빼서 찾습니다. */
    private fun newWithdrawalReasons(): List<Map<String, Any?>> =
        jdbc
            .queryForList("SELECT id::text AS id, reason::text AS reason, other_reason_text, withdrawn_on FROM withdrawal_reason")
            .filterNot { it["id"] in existingWithdrawalReasonIds }
}
