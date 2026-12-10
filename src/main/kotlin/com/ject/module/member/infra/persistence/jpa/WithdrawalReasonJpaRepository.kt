package com.ject.module.member.infra.persistence.jpa

import com.ject.module.member.domain.WithdrawalReason
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface WithdrawalReasonJpaRepository : JpaRepository<WithdrawalReason, UUID>
