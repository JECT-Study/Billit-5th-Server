package com.ject.module.notification.presentation.request

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls

/** 알림 설정 수정 요청입니다. 모든 필드는 선택이고 `null`을 보내면 거절합니다. 생략한 필드만 `null`로 남아 기존 값을 유지합니다. */
data class UpdateNotificationSettingsRequest(
    @param:JsonSetter(nulls = Nulls.FAIL)
    val isSettlementPushEnabled: Boolean? = null,
    @param:JsonSetter(nulls = Nulls.FAIL)
    val isReceivedPushEnabled: Boolean? = null,
    @param:JsonSetter(nulls = Nulls.FAIL)
    val isExpensePushEnabled: Boolean? = null,
)
