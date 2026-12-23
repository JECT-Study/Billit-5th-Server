package com.ject.module.member.infra.persistence

import com.ject.module.member.domain.AuthProvider
import com.ject.module.member.domain.Member
import com.ject.module.member.domain.MemberProfileResult
import com.ject.module.member.domain.MemberRepository
import com.ject.module.member.domain.MemberStatus
import com.ject.module.member.domain.MemberWithdrawalResult
import com.ject.module.member.domain.ProfileImageKeyResult
import com.ject.module.member.domain.RegistrationCompletionResult
import com.ject.module.member.domain.RegistrationMemberResult
import com.ject.module.member.domain.SocialMemberResult
import com.ject.module.member.domain.WithdrawalReason
import com.ject.module.member.domain.WithdrawnMemberResult
import com.ject.module.member.infra.persistence.jpa.MemberJpaRepository
import com.ject.module.member.infra.persistence.jpa.WithdrawalReasonJpaRepository
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

@Repository
class MemberRepositoryAdapter(
    private val memberJpaRepository: MemberJpaRepository,
    private val withdrawalReasonJpaRepository: WithdrawalReasonJpaRepository,
    private val clock: Clock,
) : MemberRepository {
    override fun findBySocialAccount(
        socialProvider: AuthProvider,
        socialProviderUserId: String,
    ): SocialMemberResult? {
        val member = memberJpaRepository.findBySocialProviderAndSocialProviderUserId(socialProvider, socialProviderUserId) ?: return null
        return SocialMemberResult(memberId = checkNotNull(member.id), status = member.status)
    }

    override fun createPendingMember(
        socialProvider: AuthProvider,
        socialProviderUserId: String,
        registrationTokenIssuedAt: Instant,
    ): Long? {
        val member =
            Member(
                socialProvider = socialProvider,
                socialProviderUserId = socialProviderUserId,
                nickname = null,
                marketingPushAgreedAt = null,
                marketingNightPushAgreedAt = null,
                ocrAgreedAt = null,
                status = MemberStatus.PENDING,
                withdrawnAt = null,
                profileImageKey = null,
                registrationTokenIssuedAt = registrationTokenIssuedAt,
            )
        return try {
            checkNotNull(memberJpaRepository.saveAndFlush(member).id)
        } catch (exception: DataIntegrityViolationException) {
            if (!isUniqueViolation(exception, SOCIAL_ACCOUNT_UNIQUE_CONSTRAINT)) {
                throw exception
            }
            null
        }
    }

    override fun recordRegistrationTokenIssuedIfPending(
        memberId: Long,
        issuedAt: Instant,
    ): Boolean = memberJpaRepository.updateRegistrationTokenIssuedAtByIdAndStatus(memberId, MemberStatus.PENDING, issuedAt) == 1

    override fun findActiveProfile(memberId: Long): MemberProfileResult? = memberJpaRepository.findProfile(memberId, MemberStatus.ACTIVE)

    override fun findRegistrationMember(memberId: Long): RegistrationMemberResult? = memberJpaRepository.findRegistrationMember(memberId)

    override fun completeRegistrationIfPending(
        memberId: Long,
        nickname: String,
        ocrAgreedAt: Instant?,
    ): RegistrationCompletionResult {
        val updated =
            memberJpaRepository.completeRegistrationIfPending(
                id = memberId,
                pendingStatus = MemberStatus.PENDING,
                completedStatus = MemberStatus.ACTIVE,
                nickname = nickname,
                ocrAgreedAt = ocrAgreedAt,
                updatedAt = clock.instant(),
            )
        return if (updated == 1) RegistrationCompletionResult.COMPLETED else RegistrationCompletionResult.NOT_PENDING
    }

    override fun findActiveMemberForUpdate(memberId: Long): Member? =
        memberJpaRepository.findByIdAndStatusForUpdate(memberId, MemberStatus.ACTIVE)

    override fun changeProfileImageKey(
        memberId: Long,
        profileImageKey: String,
    ) {
        val updated = memberJpaRepository.updateProfileImageKey(memberId, profileImageKey, clock.instant())
        check(updated == 1) { "잠근 회원의 프로필 이미지 키를 바꾸지 못했습니다." }
    }

    override fun findActiveProfileImageKeys(memberIds: Collection<Long>): List<ProfileImageKeyResult> {
        if (memberIds.isEmpty()) {
            return emptyList()
        }
        return memberJpaRepository.findProfileImageKeys(memberIds, MemberStatus.ACTIVE)
    }

    override fun isOcrAgreed(memberId: Long): Boolean =
        memberJpaRepository.existsByIdAndStatusAndOcrAgreedAtIsNotNull(memberId, MemberStatus.ACTIVE)

    override fun changeOcrAgreedAt(
        memberId: Long,
        ocrAgreedAt: Instant?,
    ) {
        memberJpaRepository.updateOcrAgreedAt(memberId, ocrAgreedAt, clock.instant())
    }

    override fun isMarketingPushEnabled(memberId: Long): Boolean =
        memberJpaRepository.existsByIdAndStatusAndMarketingPushAgreedAtIsNotNull(memberId, MemberStatus.ACTIVE)

    override fun enableMarketingPush(
        memberId: Long,
        agreedAt: Instant,
    ): Boolean = memberJpaRepository.enableMarketingPush(memberId, MemberStatus.ACTIVE, agreedAt) == 1

    override fun disableMarketingPush(
        memberId: Long,
        updatedAt: Instant,
    ): Boolean = memberJpaRepository.disableMarketingPush(memberId, MemberStatus.ACTIVE, updatedAt) == 1

    override fun findWithdrawnMembers(memberIds: Collection<Long>): List<WithdrawnMemberResult> {
        if (memberIds.isEmpty()) {
            return emptyList()
        }
        return memberJpaRepository.findWithdrawnMembers(memberIds)
    }

    override fun withdrawIfActive(
        memberId: Long,
        withdrawnAt: Instant,
        joinedBefore: Instant?,
    ): MemberWithdrawalResult? {
        val member = memberJpaRepository.findByIdAndStatusForUpdate(memberId, MemberStatus.ACTIVE) ?: return null
        if (joinedBefore != null && checkNotNull(member.createdAt) >= joinedBefore) return null
        memberJpaRepository.withdraw(memberId, MemberStatus.WITHDRAWN, withdrawnAt)
        return MemberWithdrawalResult(
            profileImageKey = member.profileImageKey,
            kakaoUserId = member.socialProviderUserId.takeIf { member.socialProvider == AuthProvider.KAKAO },
        )
    }

    override fun lockIfNotWithdrawn(memberId: Long): Boolean =
        memberJpaRepository.findByIdAndStatusNotForShare(memberId, MemberStatus.WITHDRAWN) != null

    override fun saveWithdrawalReasons(reasons: List<WithdrawalReason>) {
        withdrawalReasonJpaRepository.saveAll(reasons)
    }

    override fun deleteWithdrawalReasonsWithdrawnBefore(cutoff: LocalDate): Int =
        withdrawalReasonJpaRepository.deleteByWithdrawnOnBefore(cutoff)

    private fun isUniqueViolation(
        exception: DataIntegrityViolationException,
        constraintName: String,
    ): Boolean {
        val violation =
            generateSequence(exception.cause) { it.cause }
                .filterIsInstance<ConstraintViolationException>()
                .firstOrNull() ?: return false
        return violation.sqlState == UNIQUE_VIOLATION_SQL_STATE &&
            violation.constraintName.equals(constraintName, ignoreCase = true)
    }

    companion object {
        private const val UNIQUE_VIOLATION_SQL_STATE = "23505"
        private const val SOCIAL_ACCOUNT_UNIQUE_CONSTRAINT = "uq_member_social_provider_social_provider_user_id"
    }
}
