package com.ject.module.member.domain

/** 가입을 마친 회원의 프로필 화면 정보입니다. [profileImageKey]는 프로필 이미지의 객체 키이며 등록하지 않았으면 `null`입니다. */
data class MemberProfileResult(
    val memberId: Long,
    val nickname: String,
    val socialProvider: AuthProvider,
    val profileImageKey: String?,
)
