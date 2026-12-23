package com.ject.module.member.domain

/**
 * 탈퇴 처리한 회원의 지우기 전 값입니다.
 *
 * [profileImageKey]는 프로필 이미지 객체 키이며 등록하지 않았으면 `null`입니다.
 * [kakaoUserId]는 카카오로 가입한 회원의 카카오 회원번호이며 다른 소셜 제공자면 `null`입니다.
 */
data class MemberWithdrawalResult(
    val profileImageKey: String?,
    val kakaoUserId: String?,
)
