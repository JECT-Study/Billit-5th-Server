package com.ject.module.member.infra.persistence.jpa

import com.ject.module.member.domain.AuthProvider
import com.ject.module.member.domain.Member
import com.ject.module.member.domain.MemberProfileResult
import com.ject.module.member.domain.MemberStatus
import com.ject.module.member.domain.ProfileImageKeyResult
import com.ject.module.member.domain.RegistrationMemberResult
import com.ject.module.member.domain.WithdrawnMemberResult
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

interface MemberJpaRepository : JpaRepository<Member, Long> {
    fun findBySocialProviderAndSocialProviderUserId(
        socialProvider: AuthProvider,
        socialProviderUserId: String,
    ): Member?

    @Query(
        """
        SELECT new com.ject.module.member.domain.RegistrationMemberResult(m.status)
        FROM Member m
        WHERE m.id = :id
        """,
    )
    fun findRegistrationMember(
        @Param("id") id: Long,
    ): RegistrationMemberResult?

    @Query(
        """
        SELECT new com.ject.module.member.domain.MemberProfileResult(m.id, m.nickname, m.socialProvider, m.profileImageKey)
        FROM Member m
        WHERE m.id = :id
          AND m.status = :status
          AND m.nickname IS NOT NULL
        """,
    )
    fun findProfile(
        @Param("id") id: Long,
        @Param("status") status: MemberStatus,
    ): MemberProfileResult?

    @Transactional
    @Modifying
    @Query(
        """
        UPDATE Member m
        SET m.nickname = :nickname,
            m.ocrAgreedAt = :ocrAgreedAt,
            m.status = :completedStatus,
            m.updatedAt = :updatedAt
        WHERE m.id = :id
          AND m.status = :pendingStatus
        """,
    )
    fun completeRegistrationIfPending(
        @Param("id") id: Long,
        @Param("pendingStatus") pendingStatus: MemberStatus,
        @Param("completedStatus") completedStatus: MemberStatus,
        @Param("nickname") nickname: String,
        @Param("ocrAgreedAt") ocrAgreedAt: Instant?,
        @Param("updatedAt") updatedAt: Instant,
    ): Int

    /** 이미 더 늦은 발급 시각이 기록돼 있으면 그 값을 유지합니다. PostgreSQL의 `greatest`는 `NULL`을 무시합니다. */
    @Transactional
    @Modifying
    @Query(
        """
        UPDATE Member m
        SET m.registrationTokenIssuedAt = greatest(m.registrationTokenIssuedAt, :issuedAt),
            m.updatedAt = greatest(m.updatedAt, :issuedAt)
        WHERE m.id = :id
          AND m.status = :status
        """,
    )
    fun updateRegistrationTokenIssuedAtByIdAndStatus(
        @Param("id") id: Long,
        @Param("status") status: MemberStatus,
        @Param("issuedAt") issuedAt: Instant,
    ): Int

    /** 같은 조건의 회원 행을 `SELECT ... FOR UPDATE` 계열 잠금으로 조회합니다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM Member m WHERE m.id = :id AND m.status = :status")
    fun findByIdAndStatusForUpdate(
        @Param("id") id: Long,
        @Param("status") status: MemberStatus,
    ): Member?

    fun existsByIdAndStatusAndOcrAgreedAtIsNotNull(
        id: Long,
        status: MemberStatus,
    ): Boolean

    @Modifying
    @Query("UPDATE Member m SET m.ocrAgreedAt = :ocrAgreedAt, m.updatedAt = :updatedAt WHERE m.id = :id")
    fun updateOcrAgreedAt(
        @Param("id") id: Long,
        @Param("ocrAgreedAt") ocrAgreedAt: Instant?,
        @Param("updatedAt") updatedAt: Instant,
    ): Int

    fun existsByIdAndStatusAndMarketingPushAgreedAtIsNotNull(
        id: Long,
        status: MemberStatus,
    ): Boolean

    @Modifying
    @Query(
        """
        UPDATE Member m
        SET m.marketingPushAgreedAt = :agreedAt, m.updatedAt = :agreedAt
        WHERE m.id = :id AND m.status = :status AND m.marketingPushAgreedAt IS NULL
        """,
    )
    fun enableMarketingPush(
        @Param("id") id: Long,
        @Param("status") status: MemberStatus,
        @Param("agreedAt") agreedAt: Instant,
    ): Int

    @Modifying
    @Query(
        """
        UPDATE Member m
        SET m.marketingPushAgreedAt = NULL, m.updatedAt = :updatedAt
        WHERE m.id = :id AND m.status = :status AND m.marketingPushAgreedAt IS NOT NULL
        """,
    )
    fun disableMarketingPush(
        @Param("id") id: Long,
        @Param("status") status: MemberStatus,
        @Param("updatedAt") updatedAt: Instant,
    ): Int

    @Modifying
    @Query("UPDATE Member m SET m.profileImageKey = :profileImageKey, m.updatedAt = :updatedAt WHERE m.id = :id")
    fun updateProfileImageKey(
        @Param("id") id: Long,
        @Param("profileImageKey") profileImageKey: String,
        @Param("updatedAt") updatedAt: Instant,
    ): Int

    @Query(
        """
        SELECT new com.ject.module.member.domain.ProfileImageKeyResult(m.id, m.profileImageKey)
        FROM Member m
        WHERE m.id IN :ids
          AND m.status = :status
          AND m.profileImageKey IS NOT NULL
        """,
    )
    fun findProfileImageKeys(
        @Param("ids") ids: Collection<Long>,
        @Param("status") status: MemberStatus,
    ): List<ProfileImageKeyResult>

    @Query(
        """
        SELECT new com.ject.module.member.domain.WithdrawnMemberResult(m.id, m.withdrawnAt)
        FROM Member m
        WHERE m.id IN :ids
          AND m.withdrawnAt IS NOT NULL
        """,
    )
    fun findWithdrawnMembers(
        @Param("ids") ids: Collection<Long>,
    ): List<WithdrawnMemberResult>

    /** `SELECT ... FOR SHARE`로 조회합니다. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT m FROM Member m WHERE m.id = :id AND m.status <> :status")
    fun findByIdAndStatusNotForShare(
        @Param("id") id: Long,
        @Param("status") status: MemberStatus,
    ): Member?

    @Modifying(clearAutomatically = true)
    @Query(
        """
        UPDATE Member m
        SET m.status = :withdrawnStatus,
            m.withdrawnAt = :withdrawnAt,
            m.socialProviderUserId = NULL,
            m.nickname = NULL,
            m.marketingPushAgreedAt = NULL,
            m.marketingNightPushAgreedAt = NULL,
            m.ocrAgreedAt = NULL,
            m.profileImageKey = NULL,
            m.updatedAt = :withdrawnAt
        WHERE m.id = :id
        """,
    )
    fun withdraw(
        @Param("id") id: Long,
        @Param("withdrawnStatus") withdrawnStatus: MemberStatus,
        @Param("withdrawnAt") withdrawnAt: Instant,
    ): Int
}
