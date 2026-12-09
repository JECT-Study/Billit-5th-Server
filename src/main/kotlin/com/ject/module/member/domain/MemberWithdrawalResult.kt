package com.ject.module.member.domain

/** 탈퇴 처리한 회원의 지우기 전 프로필 이미지 객체 키입니다. 등록하지 않았으면 `null`입니다. */
data class MemberWithdrawalResult(
    val profileImageKey: String?,
)
