package com.ject.module.notification.infra.persistence.jpa

import com.ject.module.notification.domain.PushTicket
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface PushTicketJpaRepository : JpaRepository<PushTicket, String> {
    /** 티켓 ID는 Expo가 정하므로, `save`가 넣기 전에 행을 조회하지 않도록 바로 넣습니다. */
    @Modifying
    @Query(
        nativeQuery = true,
        value = "INSERT INTO push_ticket (id, push_token, created_at) VALUES (:id, :pushToken, :createdAt)",
    )
    fun insert(
        @Param("id") id: String,
        @Param("pushToken") pushToken: String,
        @Param("createdAt") createdAt: Instant,
    ): Int

    @Query(
        nativeQuery = true,
        value = """
        SELECT * FROM push_ticket
        WHERE created_at < :before AND (CAST(:afterId AS VARCHAR) IS NULL OR id > CAST(:afterId AS VARCHAR))
        ORDER BY id
        LIMIT :limit
        """,
    )
    fun findCreatedBefore(
        @Param("before") before: Instant,
        @Param("afterId") afterId: String?,
        @Param("limit") limit: Int,
    ): List<PushTicket>

    @Modifying
    @Query("DELETE FROM PushTicket t WHERE t.id IN :ids")
    fun deleteByIds(
        @Param("ids") ids: Collection<String>,
    ): Int

    @Modifying
    @Query("DELETE FROM PushTicket t WHERE t.createdAt < :before")
    fun deleteCreatedBefore(
        @Param("before") before: Instant,
    ): Int
}
