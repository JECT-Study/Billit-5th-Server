package com.ject.module.member.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.member.domain.MemberErrorCode
import com.ject.module.member.domain.MemberRepository
import com.ject.module.member.domain.ProfileImageType
import com.ject.module.member.usecase.port.ProfileImageStoragePort
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

/**
 * 가입을 마친 회원의 프로필 이미지를 새 이미지로 바꾸고 새 이미지의 임시 접근 주소를 반환합니다.
 *
 * 저장소 업로드를 기다리는 동안 DB 트랜잭션을 열어 두지 않도록, 업로드한 뒤 회원 행을 잠그는 짧은 트랜잭션에서 객체 키만 바꿉니다.
 */
@Service
class ChangeProfileImageUseCase(
    private val memberRepository: MemberRepository,
    private val profileImageStoragePort: ProfileImageStoragePort,
    private val transactionTemplate: TransactionTemplate,
) {
    /**
     * 1. 이미지가 비어 있으면 400 `COMMON_INVALID_REQUEST`, 5MB를 넘으면 413 `USER_PROFILE_IMAGE_TOO_LARGE`, 실제 형식이 JPEG, PNG, WebP가 아니면 415 `USER_PROFILE_IMAGE_UNSUPPORTED`입니다.
     * 2. 원본 파일명이 아닌 새 무작위 키로 이미지를 저장합니다. 저장소 실패는 [ProfileImageStoragePort]를 따릅니다.
     * 3. 회원 행을 잠그고 객체 키를 바꿉니다. 회원이 가입 완료 상태가 아니면 401이며, 이 단계가 실패하면 방금 저장한 이미지를 지웁니다.
     * 4. 커밋한 뒤 이전 이미지를 지웁니다. 지우지 못해도 변경은 성공입니다.
     *
     * 1~3단계에서 실패하면 이전 프로필 이미지는 그대로입니다.
     */
    fun change(
        memberId: Long,
        image: ByteArray,
    ): String {
        if (image.isEmpty()) {
            throw BusinessException(CommonErrorCode.INVALID_REQUEST)
        }
        if (image.size > MAX_IMAGE_BYTES) {
            throw BusinessException(MemberErrorCode.PROFILE_IMAGE_TOO_LARGE)
        }
        val imageType = ProfileImageType.of(image) ?: throw BusinessException(MemberErrorCode.PROFILE_IMAGE_UNSUPPORTED)

        val key = "profile-images/$memberId/${UUID.randomUUID()}.${imageType.extension}"
        profileImageStoragePort.upload(key, image, imageType.mediaType)

        val previousKey =
            try {
                transactionTemplate.execute {
                    val member =
                        memberRepository.findActiveMemberForUpdate(memberId) ?: throw BusinessException(CommonErrorCode.UNAUTHORIZED)
                    memberRepository.changeProfileImageKey(memberId, key)
                    member.profileImageKey
                }
            } catch (exception: Exception) {
                profileImageStoragePort.delete(key)
                throw exception
            }
        if (previousKey != null) {
            profileImageStoragePort.delete(previousKey)
        }

        return profileImageStoragePort.createDownloadUrl(key)
    }

    companion object {
        private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
    }
}
