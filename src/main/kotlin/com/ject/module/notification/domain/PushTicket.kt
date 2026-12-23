package com.ject.module.notification.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant

/**
 * Expo가 발송 요청을 접수하고 돌려준 티켓입니다. 영수증으로 실제 전달 결과를 확인하면 지웁니다.
 *
 * [pushToken]은 영수증이 `DeviceNotRegistered`일 때 지울 토큰을 찾는 데 씁니다.
 */
@Entity
@Table(name = "push_ticket")
class PushTicket(
    @field:Id
    @field:Column(name = "id")
    val id: String,
    @field:Column(name = "push_token", nullable = false)
    val pushToken: String,
    @field:Column(name = "created_at", nullable = false)
    val createdAt: Instant,
) {
    companion object {
        /** 발송한 뒤 영수증을 요청하기까지 기다리는 시간입니다. Expo는 대부분의 영수증을 15분 안에 만듭니다. */
        val RECEIPT_DELAY: Duration = Duration.ofMinutes(15)

        /** Expo가 영수증을 보관하는 기간입니다. 지나면 영수증 없이 티켓을 지웁니다. */
        val RECEIPT_RETENTION: Duration = Duration.ofHours(24)
    }
}
