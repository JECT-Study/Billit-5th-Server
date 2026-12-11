package com.ject.module.notification.domain

import java.util.UUID

/** 회원 [memberId]가 로그인 세션 [authSessionId]에 등록한 푸시 토큰입니다. */
data class PushDeviceToken(
    val authSessionId: UUID,
    val memberId: Long,
    val pushToken: String,
)
