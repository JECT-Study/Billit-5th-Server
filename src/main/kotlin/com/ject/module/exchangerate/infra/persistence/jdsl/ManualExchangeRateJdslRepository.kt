package com.ject.module.exchangerate.infra.persistence.jdsl

import com.ject.module.exchangerate.domain.ManualExchangeRate
import com.linecorp.kotlinjdsl.dsl.jpql.Jpql
import com.linecorp.kotlinjdsl.dsl.jpql.jpql
import com.linecorp.kotlinjdsl.querymodel.jpql.predicate.Predicate
import com.linecorp.kotlinjdsl.render.jpql.JpqlRenderContext
import com.linecorp.kotlinjdsl.support.hibernate.extension.createQuery
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.time.LocalDate

@Repository
class ManualExchangeRateJdslRepository(
    private val entityManager: EntityManager,
    private val jpqlRenderContext: JpqlRenderContext,
) {
    fun findRecords(
        tripId: Long,
        createdByTripMemberId: Long,
        currency: String?,
        exchangeDate: LocalDate?,
        offset: Int,
        limit: Int,
    ): List<ManualExchangeRate> {
        val query =
            jpql {
                select(entity(ManualExchangeRate::class))
                    .from(entity(ManualExchangeRate::class))
                    .where(recordCondition(tripId, createdByTripMemberId, currency, exchangeDate))
                    .orderBy(
                        path(ManualExchangeRate::exchangeDate).desc(),
                        path(ManualExchangeRate::createdAt).desc(),
                        path(ManualExchangeRate::id).desc(),
                    )
            }

        return entityManager
            .createQuery(query, jpqlRenderContext)
            .apply {
                firstResult = offset
                maxResults = limit
            }.resultList
    }

    fun countRecords(
        tripId: Long,
        createdByTripMemberId: Long,
        currency: String?,
        exchangeDate: LocalDate?,
    ): Long {
        val query =
            jpql {
                select(count(path(ManualExchangeRate::id)))
                    .from(entity(ManualExchangeRate::class))
                    .where(recordCondition(tripId, createdByTripMemberId, currency, exchangeDate))
            }

        return entityManager.createQuery(query, jpqlRenderContext).singleResult
    }

    /** 등록자가 여행에 등록한 기록 중 통화가 [currency]이고 환전 날짜가 [exchangeDate]인 기록입니다. 값이 `null`이면 그 조건을 두지 않습니다. */
    private fun Jpql.recordCondition(
        tripId: Long,
        createdByTripMemberId: Long,
        currency: String?,
        exchangeDate: LocalDate?,
    ): Predicate =
        and(
            path(ManualExchangeRate::tripId).equal(tripId),
            path(ManualExchangeRate::createdByTripMemberId).equal(createdByTripMemberId),
            currency?.let { path(ManualExchangeRate::currency).equal(it) },
            exchangeDate?.let { path(ManualExchangeRate::exchangeDate).equal(it) },
        )
}
