package com.ject.module.member.infra.persistence.jpa

import com.ject.module.member.domain.MemberConsent
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface MemberConsentJpaRepository : JpaRepository<MemberConsent, Long> {
    @Modifying
    @Query("DELETE FROM MemberConsent c WHERE c.memberId IN (SELECT m.id FROM Member m WHERE m.withdrawnAt <= :cutoff)")
    fun deleteByMembersWithdrawnAtOrBefore(
        @Param("cutoff") cutoff: Instant,
    ): Int
}
