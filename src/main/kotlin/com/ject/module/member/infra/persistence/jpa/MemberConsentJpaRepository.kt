package com.ject.module.member.infra.persistence.jpa

import com.ject.module.member.domain.MemberConsent
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface MemberConsentJpaRepository : JpaRepository<MemberConsent, Long> {
    /** 약관 종류별 가장 최근 동의 이력의 동의 여부입니다. 약관 버전은 구분하지 않습니다. */
    @Query(
        """
        SELECT DISTINCT ON (p.type) p.type::text AS type, c.agreed AS agreed
        FROM member_consent c
        JOIN policy p ON p.id = c.policy_id
        WHERE c.member_id = :memberId
          AND p.type::text IN (:types)
        ORDER BY p.type, c.created_at DESC, c.id DESC
        """,
        nativeQuery = true,
    )
    fun findLatestAgreements(
        @Param("memberId") memberId: Long,
        @Param("types") types: Collection<String>,
    ): List<LatestAgreement>

    interface LatestAgreement {
        val type: String
        val agreed: Boolean
    }

    @Modifying
    @Query("DELETE FROM MemberConsent c WHERE c.memberId IN (SELECT m.id FROM Member m WHERE m.withdrawnAt <= :cutoff)")
    fun deleteByMembersWithdrawnAtOrBefore(
        @Param("cutoff") cutoff: Instant,
    ): Int
}
