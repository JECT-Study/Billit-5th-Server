package com.ject.module.member.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.member.domain.MemberRepository
import com.ject.module.member.domain.MyProfileResult
import com.ject.module.member.usecase.port.ProfileImageStoragePort
import org.springframework.stereotype.Service

/** 설정과 프로필 화면에 표시할 본인 계정 정보를 조회합니다. 가입을 마친 회원만 조회할 수 있고, 그 밖이면 401입니다. */
@Service
class GetMyProfileUseCase(
    private val memberRepository: MemberRepository,
    private val profileImageStoragePort: ProfileImageStoragePort,
) {
    /** 프로필 이미지를 등록했으면 1시간 동안 열 수 있는 이미지 주소를 함께 반환하고, 없으면 주소는 `null`입니다. */
    fun get(memberId: Long): MyProfileResult {
        val profile = memberRepository.findActiveProfile(memberId) ?: throw BusinessException(CommonErrorCode.UNAUTHORIZED)

        val profileImageUrl = profile.profileImageKey?.let { profileImageStoragePort.createDownloadUrl(it) }

        return MyProfileResult(
            memberId = profile.memberId,
            nickname = profile.nickname,
            socialProvider = profile.socialProvider,
            profileImageUrl = profileImageUrl,
        )
    }
}
