package com.ject.module.notification.presentation.request

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min

/** 알림함 목록 조회 요청입니다. 정렬은 받은 시각의 역순으로 고정이라 `sort`는 받지 않습니다. */
data class ListNotificationsRequest(
    @field:Min(0)
    val page: Int = 0,
    @field:Min(1)
    @field:Max(100)
    val size: Int = 20,
)
