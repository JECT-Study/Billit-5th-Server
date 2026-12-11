package com.ject.module.notification.domain

import java.time.Instant

interface NotificationSettingRepository {
    /** 회원의 알림 설정을 반환합니다. 설정을 바꾼 적이 없으면 [NotificationSettings.DEFAULT]입니다. */
    fun find(memberId: Long): NotificationSettings

    /** 회원별 알림 설정을 반환합니다. 설정을 바꾼 적이 없는 회원은 [NotificationSettings.DEFAULT]입니다. */
    fun findAll(memberIds: Collection<Long>): Map<Long, NotificationSettings>

    /**
     * `null`이 아닌 설정만 바꾸고 바뀐 뒤의 설정을 반환합니다. 행이 없으면 `null`인 설정을 켜진 값으로 채워 만듭니다.
     *
     * 조건부 UPSERT 한 번이므로 같은 회원의 동시 수정은 각 요청이 보낸 설정만 반영합니다. DB 오류는 그대로 던집니다.
     *
     * - 호출 전 검증: 회원 행을 공유 잠금으로 잠가 탈퇴하지 않은 회원인지 확인합니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다.
     */
    fun update(
        memberId: Long,
        settlementPushEnabled: Boolean?,
        receivedPushEnabled: Boolean?,
        expensePushEnabled: Boolean?,
        updatedAt: Instant,
    ): NotificationSettings

    /**
     * 회원의 알림 설정을 지웁니다. 회원 탈퇴에서 호출합니다. 행이 없으면 아무것도 하지 않습니다. DB 오류는 그대로 던집니다.
     *
     * - 호출 전 검증: 회원 행을 먼저 잠가, 탈퇴 중에 설정 행이 새로 생기지 않게 합니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다.
     */
    fun deleteByMemberId(memberId: Long)
}
