package com.ject.module.member.domain

/** 내 프로필 조회 결과입니다. [profileImageUrl]은 1시간 동안 열 수 있는 프로필 이미지 주소이며 등록한 이미지가 없으면 `null`입니다. */
data class MyProfileResult(
    val memberId: Long,
    val nickname: String,
    val socialProvider: AuthProvider,
    val profileImageUrl: String?,
)
