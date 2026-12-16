package com.ject.module.member.domain

/** 회원과 그 회원이 등록한 프로필 이미지의 객체 키입니다. */
data class ProfileImageKeyResult(
    val memberId: Long,
    val profileImageKey: String,
)
