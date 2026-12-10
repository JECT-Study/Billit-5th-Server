package com.ject.module.member.usecase

import com.ject.external.storage.ObjectStorage
import com.ject.external.storage.ObjectStorageException
import com.ject.external.storage.ObjectStorageFailureReason
import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.member.domain.MemberRepository
import com.ject.module.member.infra.client.ObjectStorageProfileImageAdapter
import com.ject.module.member.infra.client.UnavailableProfileImageStorageAdapter
import com.ject.module.member.usecase.port.ProfileImageStoragePort
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate

class ChangeProfileImageUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var memberRepository: MemberRepository

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var objectStorage: ObjectStorage

    private val memberIds = mutableListOf<Long>()

    init {
        afterEach {
            memberIds.forEach { id -> jdbc.update("DELETE FROM member WHERE id = ?", id) }
            memberIds.clear()
        }

        test("가입을 마친 회원이 아니면 401이고 방금 저장한 이미지를 저장소에서 지운다") {
            // given
            val memberId = createMember("WITHDRAWN", profileImageKey = null)
            val uploadedKeys = mutableListOf<String>()
            val storage = ObjectStorageProfileImageAdapter(objectStorage)
            val recordingStorage =
                object : ProfileImageStoragePort by storage {
                    override fun upload(
                        key: String,
                        image: ByteArray,
                        mediaType: String,
                    ) {
                        uploadedKeys.add(key)
                        storage.upload(key, image, mediaType)
                    }
                }
            val changeProfileImageUseCase = ChangeProfileImageUseCase(memberRepository, recordingStorage, transactionTemplate)

            // when
            val exception = shouldThrow<BusinessException> { changeProfileImageUseCase.change(memberId, PNG) }

            // then
            val uploadedObjectLookup = shouldThrow<ObjectStorageException> { objectStorage.head(uploadedKeys.single()) }
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.UNAUTHORIZED
                uploadedObjectLookup.reason shouldBe ObjectStorageFailureReason.NOT_FOUND
                findProfileImageKey(memberId) shouldBe null
            }
        }

        test("오브젝트 스토리지를 끈 환경이면 503이고 프로필 이미지 키를 바꾸지 않는다") {
            // given
            val memberId = createMember("ACTIVE", profileImageKey = "profile-images/previous.png")
            val changeProfileImageUseCase =
                ChangeProfileImageUseCase(memberRepository, UnavailableProfileImageStorageAdapter(), transactionTemplate)

            // when
            val exception = shouldThrow<BusinessException> { changeProfileImageUseCase.change(memberId, PNG) }

            // then
            assertSoftly {
                exception.errorCode shouldBe CommonErrorCode.SERVICE_UNAVAILABLE
                findProfileImageKey(memberId) shouldBe "profile-images/previous.png"
            }
        }
    }

    private fun createMember(
        status: String,
        profileImageKey: String?,
    ): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, nickname, status, profile_image_key, created_at, updated_at) " +
                        "VALUES ('GOOGLE', '여행하는고래', ?::member_status, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    status,
                    profileImageKey,
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun findProfileImageKey(memberId: Long): String? =
        jdbc.queryForObject("SELECT profile_image_key FROM member WHERE id = ?", String::class.java, memberId)

    companion object {
        private val PNG = byteArrayOf(0x89.toByte()) + "PNG\r\n\u001A\n".toByteArray() + ByteArray(16)
    }
}
