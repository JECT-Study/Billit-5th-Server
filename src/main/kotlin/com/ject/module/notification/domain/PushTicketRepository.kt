package com.ject.module.notification.domain

import java.time.Instant

/** 저장과 삭제는 호출하는 쪽의 트랜잭션이 필요합니다. DB 오류는 그대로 던집니다. */
interface PushTicketRepository {
    /** 접수된 티켓을 저장합니다. */
    fun saveAll(tickets: List<PushTicket>)

    /** [before]보다 먼저 만든 티켓을 티켓 ID 순서로 [afterId] 다음부터 [limit]건 반환합니다. [afterId]가 `null`이면 처음부터 반환합니다. */
    fun findCreatedBefore(
        before: Instant,
        afterId: String?,
        limit: Int,
    ): List<PushTicket>

    /** 티켓을 지웁니다. 없는 ID는 무시합니다. */
    fun deleteByIds(ids: Collection<String>)

    /** [before]보다 먼저 만든 티켓을 모두 지우고 지운 건수를 반환합니다. */
    fun deleteCreatedBefore(before: Instant): Int
}
