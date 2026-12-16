package com.ject.module.notification.event

/** 회원이 마케팅 알림을 켜서 광고성 정보 수신에 동의했습니다. 동의 알림을 그 회원에게 보내는 데 쓰며, 끄는 경우에는 발행하지 않습니다. */
data class MarketingPushAgreed(
    val memberId: Long,
)
