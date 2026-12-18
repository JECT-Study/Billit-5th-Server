package com.ject.module.member.infra.persistence.jpa

import com.ject.module.member.domain.WithdrawalReason
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.util.UUID

interface WithdrawalReasonJpaRepository : JpaRepository<WithdrawalReason, UUID> {
    @Modifying
    @Query("DELETE FROM WithdrawalReason r WHERE r.withdrawnOn < :cutoff")
    fun deleteByWithdrawnOnBefore(
        @Param("cutoff") cutoff: LocalDate,
    ): Int
}
