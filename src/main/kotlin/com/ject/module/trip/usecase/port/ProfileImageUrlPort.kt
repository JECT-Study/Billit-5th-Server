package com.ject.module.trip.usecase.port

/** 여행 상세에 보여 줄 참여자의 프로필 이미지 임시 접근 주소를 만듭니다. */
interface ProfileImageUrlPort {
    /** [profileImageKey]의 이미지를 1시간 동안 열 수 있는 주소를 반환합니다. 주소를 만들 수 없으면 WARN 로그를 남기고 `null`을 반환합니다. */
    fun createUrl(profileImageKey: String): String?
}
