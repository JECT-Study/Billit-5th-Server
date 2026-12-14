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
