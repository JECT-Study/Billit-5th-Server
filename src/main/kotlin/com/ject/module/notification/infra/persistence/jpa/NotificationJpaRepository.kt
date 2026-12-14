package com.ject.module.notification.infra.persistence.jpa

import com.ject.module.notification.domain.Notification
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface NotificationJpaRepository : JpaRepository<Notification, Long> {
    @Query(
        nativeQuery = true,
        value = """
        SELECT *
        FROM notification n
        WHERE n.member_id = :memberId
          AND n.created_at >= :since
        ORDER BY n.created_at DESC, n.id DESC
        OFFSET :offset LIMIT :size
        """,
    )
    fun findReceived(
        @Param("memberId") memberId: Long,
        @Param("since") since: Instant,
        @Param("offset") offset: Int,
        @Param("size") size: Int,
    ): List<Notification>

    @Query("SELECT count(n) FROM Notification n WHERE n.memberId = :memberId AND n.createdAt >= :since")
    fun countReceived(
        @Param("memberId") memberId: Long,
        @Param("since") since: Instant,
    ): Long

    @Query(
        "SELECT count(n) FROM Notification n WHERE n.memberId = :memberId AND n.createdAt >= :since AND n.readAt IS NULL",
    )
    fun countUnread(
        @Param("memberId") memberId: Long,
        @Param("since") since: Instant,
    ): Long

    /** 이미 읽은 알림도 바꾼 행으로 세도록, 읽은 시각은 비어 있을 때만 채웁니다. */
    @Modifying
    @Query(
        nativeQuery = true,
        value = """
        UPDATE notification
        SET read_at = COALESCE(read_at, :readAt)
        WHERE id = :notificationId
          AND member_id = :memberId
          AND created_at >= :since
        """,
    )
    fun markRead(
        @Param("notificationId") notificationId: Long,
        @Param("memberId") memberId: Long,
        @Param("since") since: Instant,
        @Param("readAt") readAt: Instant,
    ): Int

    @Modifying
    @Query(
        "UPDATE Notification n SET n.readAt = :readAt WHERE n.memberId = :memberId AND n.createdAt >= :since AND n.readAt IS NULL",
    )
    fun markAllRead(
        @Param("memberId") memberId: Long,
        @Param("since") since: Instant,
        @Param("readAt") readAt: Instant,
    ): Int

    @Modifying
    @Query("DELETE FROM Notification n WHERE n.createdAt < :cutoff")
    fun deleteCreatedBefore(
        @Param("cutoff") cutoff: Instant,
    ): Int

    @Modifying
    @Query("DELETE FROM Notification n WHERE n.memberId = :memberId")
    fun deleteByMemberId(
        @Param("memberId") memberId: Long,
    ): Int

    @Modifying
    @Query("DELETE FROM Notification n WHERE n.expenseId = :expenseId")
    fun deleteByExpenseId(
        @Param("expenseId") expenseId: Long,
    ): Int
}
