package com.ject.module.settlement.infra.persistence.jdsl

import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementStatus
import com.linecorp.kotlinjdsl.dsl.jpql.Jpql
import com.linecorp.kotlinjdsl.dsl.jpql.jpql
import com.linecorp.kotlinjdsl.querymodel.jpql.predicate.Predicate
import com.linecorp.kotlinjdsl.render.jpql.JpqlRenderContext
import com.linecorp.kotlinjdsl.support.hibernate.extension.createQuery
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository

@Repository
class SettlementJdslRepository(
    private val entityManager: EntityManager,
    private val jpqlRenderContext: JpqlRenderContext,
) {
    fun findPublishedSettlements(
        tripId: Long,
        status: SettlementStatus?,
        offset: Int,
        limit: Int,
    ): List<Settlement> {
        val query =
            jpql {
                select(entity(Settlement::class))
                    .from(entity(Settlement::class))
                    .where(publishedCondition(tripId, status))
                    .orderBy(path(Settlement::createdAt).desc(), path(Settlement::id).desc())
            }

        return entityManager
            .createQuery(query, jpqlRenderContext)
            .apply {
                firstResult = offset
                maxResults = limit
            }.resultList
    }

    fun countPublishedSettlements(
        tripId: Long,
        status: SettlementStatus?,
    ): Long {
        val query =
            jpql {
                select(count(path(Settlement::id)))
                    .from(entity(Settlement::class))
                    .where(publishedCondition(tripId, status))
            }

        return entityManager.createQuery(query, jpqlRenderContext).singleResult
    }

    /** 여행의 논리 삭제하지 않은 정산 중 `DRAFT`가 아닌 정산입니다. [status]가 있으면 그 상태로 제한합니다. */
    private fun Jpql.publishedCondition(
        tripId: Long,
        status: SettlementStatus?,
    ): Predicate =
        and(
            path(Settlement::tripId).equal(tripId),
            path(Settlement::deletedAt).isNull(),
            path(Settlement::status).notEqual(SettlementStatus.DRAFT),
            status?.let { path(Settlement::status).equal(it) },
        )
}
