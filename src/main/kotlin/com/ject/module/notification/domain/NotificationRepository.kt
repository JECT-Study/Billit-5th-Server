package com.ject.module.notification.domain

import java.time.Instant

interface NotificationRepository {
    fun saveAll(notifications: List<Notification>)

    /** [memberId]가 [since] 이후에 받은 알림을 받은 시각의 역순, 같으면 알림 ID의 역순으로 조회합니다. */
    fun findReceived(
        memberId: Long,
        since: Instant,
        offset: Int,
        size: Int,
    ): List<Notification>

    /** [memberId]가 [since] 이후에 받은 알림의 수입니다. */
    fun countReceived(
        memberId: Long,
        since: Instant,
    ): Long

    /** [memberId]가 [since] 이후에 받은 알림 중 읽지 않은 알림의 수입니다. */
    fun countUnread(
        memberId: Long,
        since: Instant,
    ): Long

    /**
     * [memberId]가 [since] 이후에 받은 알림 [notificationId]를 [readAt]에 읽은 것으로 바꿉니다. 이미 읽었으면 읽은 시각을 바꾸지 않습니다.
     * 그런 알림이 없으면 `false`를 반환합니다. 트랜잭션은 호출하는 UseCase가 엽니다.
     */
    fun markRead(
        notificationId: Long,
        memberId: Long,
        since: Instant,
        readAt: Instant,
    ): Boolean

    /** [memberId]가 [since] 이후에 받은 읽지 않은 알림을 모두 [readAt]에 읽은 것으로 바꿉니다. 트랜잭션은 호출하는 UseCase가 엽니다. */
    fun markAllRead(
        memberId: Long,
        since: Instant,
        readAt: Instant,
    )

    /** [cutoff] 이전에 저장한 알림을 지우고 지운 행 수를 반환합니다. 트랜잭션은 호출하는 UseCase가 엽니다. */
    fun deleteCreatedBefore(cutoff: Instant): Int

    /**
     * 회원이 받은 알림을 모두 지웁니다. 회원 탈퇴에서 호출합니다. 알림이 없으면 아무것도 하지 않습니다. DB 오류는 그대로 던집니다.
     *
     * - 호출 전 검증: 회원 행을 먼저 잠급니다. 알림 저장도 받는 회원의 행을 먼저 잠그므로, 탈퇴가 알림을 지운 뒤 새 알림이 생기지 않습니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다.
     */
    fun deleteByMemberId(memberId: Long)

    /**
     * 지출 [expenseId]의 알림을 지웁니다. 지출 행을 영구 삭제하기 전에 호출해야 외래 키 위반이 나지 않습니다. DB 오류는 그대로 던집니다.
     *
     * - 트랜잭션: 지출 삭제와 같은 트랜잭션에 참여합니다.
     */
    fun deleteByExpenseId(expenseId: Long)
}
