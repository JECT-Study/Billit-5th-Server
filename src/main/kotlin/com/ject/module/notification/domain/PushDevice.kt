package com.ject.module.notification.domain

import com.ject.global.persistence.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.util.UUID

/** 로그인 세션 하나에 등록한 Expo 푸시 토큰입니다. 등록과 교체는 [PushDeviceRepository]가 조건부 쿼리로 처리합니다. */
@Entity
@Table(name = "push_device")
class PushDevice(
    @field:Column(name = "auth_session_id", nullable = false)
    val authSessionId: UUID,
    @field:Column(name = "member_id", nullable = false)
    val memberId: Long,
    @field:Column(name = "push_token", nullable = false)
    val pushToken: String,
) : BaseEntity() {
    @field:Id
    @field:GeneratedValue(strategy = GenerationType.IDENTITY)
    @field:Column(name = "id")
    var id: Long? = null
        protected set
}
