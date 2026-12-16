package com.ject.module.member.infra.persistence

import com.ject.module.member.domain.MemberConsent
import com.ject.module.member.domain.MemberRegistrationRepository
import com.ject.module.member.domain.Policy
import com.ject.module.member.domain.PolicyType
import com.ject.module.member.infra.persistence.jpa.MemberConsentJpaRepository
import com.ject.module.member.infra.persistence.jpa.PolicyJpaRepository
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class MemberRegistrationRepositoryAdapter(
    private val policyJpaRepository: PolicyJpaRepository,
    private val memberConsentJpaRepository: MemberConsentJpaRepository,
) : MemberRegistrationRepository {
    override fun findCurrentSignupPolicies(now: Instant): List<Policy> = findCurrentPolicies(PolicyType.SIGNUP_TYPES, now)

    override fun findCurrentPolicy(
        type: PolicyType,
        now: Instant,
    ): Policy? = findCurrentPolicies(setOf(type), now).singleOrNull()

    private fun findCurrentPolicies(
        types: Set<PolicyType>,
        now: Instant,
    ): List<Policy> =
        policyJpaRepository
            .findByTypeInAndEffectiveAtLessThanEqual(types, now)
            .groupBy { it.type }
            .values
            .map { versions -> versions.maxWith(compareBy<Policy> { it.effectiveAt }.thenBy { checkNotNull(it.id) }) }
            .sortedBy { it.type }

    override fun findLatestAgreements(
        memberId: Long,
        types: Collection<PolicyType>,
    ): Map<PolicyType, Boolean> =
        memberConsentJpaRepository
            .findLatestAgreements(memberId, types.map { it.name })
            .associate { PolicyType.valueOf(it.type) to it.agreed }

    override fun saveConsents(consents: List<MemberConsent>) {
        memberConsentJpaRepository.saveAll(consents)
    }

    override fun deleteConsentsOfMembersWithdrawnAtOrBefore(cutoff: Instant): Int =
        memberConsentJpaRepository.deleteByMembersWithdrawnAtOrBefore(cutoff)
}
