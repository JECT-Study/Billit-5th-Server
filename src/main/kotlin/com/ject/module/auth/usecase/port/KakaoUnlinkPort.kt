package com.ject.module.auth.usecase.port

/** 카카오로 가입한 회원의 앱 연결을 끊습니다. */
interface KakaoUnlinkPort {
    /**
     * 카카오 회원번호 [kakaoUserId]의 앱 연결을 끊습니다. 어드민 키가 설정되지 않았으면 카카오를 호출하지 않습니다.
     *
     * 카카오가 거절하거나 장애·타임아웃이면 `AUTH_SOCIAL_PROVIDER_UNAVAILABLE`로 실패합니다.
     */
    fun unlink(kakaoUserId: String)
}
