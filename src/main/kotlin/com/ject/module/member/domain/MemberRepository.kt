package com.ject.module.member.domain

import java.time.Instant
import java.time.LocalDate

interface MemberRepository {
    /** 제공자와 외부 사용자 ID(`sub`)로 회원을 찾습니다. 탈퇴로 외부 사용자 ID를 지운 회원은 찾지 않습니다. */
    fun findBySocialAccount(
        socialProvider: AuthProvider,
        socialProviderUserId: String,
    ): SocialMemberResult?

    /**
     * 처음 소셜 로그인한 사용자를 가입 중(`PENDING`) 회원으로 저장하고 회원 ID를 반환합니다.
     *
     * - 호출 전 검증: 호출하는 쪽이 ID 토큰을 검증하고 같은 소셜 계정의 회원이 없는지 조회합니다.
     * - [registrationTokenIssuedAt]은 이 회원에게 발급할 가입 전용 토큰의 발급 시각이며 마지막 가입 전용 토큰 발급 시각으로 함께 저장합니다.
     * - 같은 소셜 계정의 회원이 그 사이 저장됐으면 `uq_member_social_provider_social_provider_user_id` 위반으로 판단해 `null`을 반환합니다. 다른 DB 오류는 그대로 던집니다.
     * - 트랜잭션: 자체 트랜잭션에서 저장하고 커밋합니다. 중복 위반 뒤 다시 조회할 수 있도록 다른 트랜잭션 안에서 호출하지 않습니다.
     */
    fun createPendingMember(
        socialProvider: AuthProvider,
        socialProviderUserId: String,
        registrationTokenIssuedAt: Instant,
    ): Long?

    /**
     * 가입 중(`PENDING`) 회원의 마지막 가입 전용 토큰 발급 시각에 [issuedAt]을 기록하고 `true`를 반환합니다.
     *
     * - 호출 시점: 가입 전용 토큰을 발급하기 전에 호출하고, `true`일 때만 같은 [issuedAt]으로 토큰을 발급합니다.
     * - 변경 조건: 회원이 가입 중일 때만 기록합니다. 회원이 가입을 완료했거나 탈퇴했거나 주기 삭제로 지워졌으면 기록하지 않고 `false`를 반환합니다.
     * - 같은 회원의 로그인이 겹쳐 더 늦은 발급 시각이 이미 기록돼 있으면 그 값을 유지하고 `true`를 반환합니다. 기록된 시각은 발급한 모든 가입 전용 토큰의 발급 시각보다 앞서지 않습니다.
     * - 주기 삭제는 DB 함수 `delete_expired_pending_members`가 이 시각이 오래된 가입 중 회원 행을 잠근 뒤 지웁니다.
     *   주기 삭제가 회원 행을 먼저 잠갔으면 삭제 커밋을 기다린 뒤 `false`를 반환하고, 이 변경이 먼저 커밋되면 주기 삭제는 그 회원을 지우지 않습니다.
     * - 트랜잭션: 조건부 UPDATE 한 번을 자체 트랜잭션에서 커밋합니다. DB 오류는 그대로 던집니다.
     */
    fun recordRegistrationTokenIssuedIfPending(
        memberId: Long,
        issuedAt: Instant,
    ): Boolean

    /** 가입 절차에서 확인할 회원의 현재 상태를 조회합니다. 영속성 컨텍스트에 남은 값이 아니라 조회 시점의 DB 값을 반환합니다. */
    fun findRegistrationMember(memberId: Long): RegistrationMemberResult?

    /** 가입을 마친(`ACTIVE`) 회원의 프로필을 조회합니다. 회원이 없거나 가입 중·탈퇴 상태면 `null`입니다. */
    fun findActiveProfile(memberId: Long): MemberProfileResult?

    /**
     * 가입 중(`PENDING`) 회원에게 닉네임과 영수증 국외 이전 동의 시각을 저장하고 가입 완료(`ACTIVE`)로 바꿉니다.
     *
     * - 호출 전 검증: 호출하는 쪽이 닉네임 형식과 필수 약관 동의를 확인합니다.
     * - 변경 조건: 회원이 가입 중일 때만 바꿉니다. 같은 회원의 요청이 동시에 오면 한 건만 [RegistrationCompletionResult.COMPLETED]이고 나머지는 [RegistrationCompletionResult.NOT_PENDING]입니다.
     * - 닉네임은 다른 회원과 겹쳐도 됩니다. DB 오류는 그대로 던집니다.
     * - 트랜잭션: 호출하는 UseCase의 트랜잭션에 참여합니다.
     */
    fun completeRegistrationIfPending(
        memberId: Long,
        nickname: String,
        ocrAgreedAt: Instant?,
    ): RegistrationCompletionResult

    /**
     * 가입을 마친(`ACTIVE`) 회원을 행 잠금으로 조회합니다. 회원이 없거나 가입 중·탈퇴 상태면 `null`입니다.
     *
     * 프로필 이미지를 바꾸는 동안 같은 회원의 다른 변경이 이전 객체 키를 함께 읽지 못하게 합니다.
     * 트랜잭션: 호출하는 쪽의 트랜잭션이 필요하며, 잠금은 그 트랜잭션이 끝날 때 풀립니다.
     */
    fun findActiveMemberForUpdate(memberId: Long): Member?

    /** 회원의 프로필 이미지 객체 키를 [profileImageKey]로 바꿉니다. 호출하는 쪽이 [findActiveMemberForUpdate]로 회원을 잠근 트랜잭션 안에서 호출합니다. */
    fun changeProfileImageKey(
        memberId: Long,
        profileImageKey: String,
    )

    /**
     * [memberIds] 중 가입을 마친(`ACTIVE`) 회원이 등록한 프로필 이미지 객체 키를 한 번의 쿼리로 조회합니다.
     * 프로필 이미지를 등록하지 않았거나 가입 중·탈퇴 상태이거나 없는 회원은 결과에서 빠지며 순서는 보장하지 않습니다. [memberIds]가 비어 있으면 조회하지 않습니다.
     */
    fun findActiveProfileImageKeys(memberIds: Collection<Long>): List<ProfileImageKeyResult>

    /** 가입을 마친(`ACTIVE`) 회원이 영수증 인식을 위한 개인정보 국외 이전에 동의했는지 조회합니다. 회원이 없거나 가입 중·탈퇴 상태이면 `false`입니다. */
    fun isOcrAgreed(memberId: Long): Boolean

    /**
     * 회원의 영수증 국외 이전 동의 시각을 [ocrAgreedAt]으로 바꿉니다. 철회하면 `null`입니다.
     *
     * 호출하는 쪽이 [findActiveMemberForUpdate]로 회원을 잠근 트랜잭션 안에서 호출하고, 같은 트랜잭션에서 동의 이력을 함께 저장합니다.
     */
    fun changeOcrAgreedAt(
        memberId: Long,
        ocrAgreedAt: Instant?,
    )

    /** 가입을 마친(`ACTIVE`) 회원이 마케팅 알림을 켰는지 조회합니다. 회원이 없거나 가입 중·탈퇴 상태이면 `false`입니다. */
    fun isMarketingPushEnabled(memberId: Long): Boolean

    /**
     * 마케팅 알림을 꺼져 있을 때만 켜고, 바뀌었으면 `true`를 반환합니다. 이미 켜져 있거나 회원이 가입을 마친 상태가 아니면 바꾸지 않고 `false`입니다.
     *
     * 호출하는 쪽이 [findActiveMemberForUpdate]로 회원을 잠근 트랜잭션 안에서 호출하고, `true`일 때만 같은 트랜잭션에서 동의 이력을 저장합니다.
     */
    fun enableMarketingPush(
        memberId: Long,
        agreedAt: Instant,
    ): Boolean

    /** 마케팅 알림을 켜져 있을 때만 끄고, 바뀌었으면 `true`를 반환합니다. 호출 조건은 [enableMarketingPush]와 같습니다. */
    fun disableMarketingPush(
        memberId: Long,
        updatedAt: Instant,
    ): Boolean

    /** [memberIds] 중 탈퇴 시각이 기록된 회원과 그 탈퇴 시각을 조회합니다. 탈퇴 시각이 없거나 없는 회원은 결과에서 빠지며 순서는 보장하지 않습니다. */
    fun findWithdrawnMembers(memberIds: Collection<Long>): List<WithdrawnMemberResult>

    /**
     * 가입을 마친(`ACTIVE`) 회원 행을 잠그고 탈퇴(`WITHDRAWN`)로 바꿉니다. 탈퇴 시각을 [withdrawnAt]으로 기록하고 소셜 식별값, 계정 닉네임,
     * 선택 동의 시각과 프로필 이미지 객체 키를 지웁니다.
     *
     * - 반환값: 탈퇴 처리했으면 지우기 전 프로필 이미지 객체 키를 담아 반환하고, 회원이 없거나 가입을 마친 회원이 아니면 바꾸지 않고 `null`을 반환합니다.
     * - [joinedBefore]를 지정하면 그 시각이나 그 뒤에 가입을 시작한 회원은 바꾸지 않고 `null`을 반환합니다.
     * - 같은 회원의 요청이 동시에 오면 늦은 요청은 앞 요청의 커밋을 기다린 뒤 `null`을 받습니다.
     * - 트랜잭션: 잠금과 변경이 호출하는 UseCase의 트랜잭션에 참여합니다.
     */
    fun withdrawIfActive(
        memberId: Long,
        withdrawnAt: Instant,
        joinedBefore: Instant? = null,
    ): MemberWithdrawalResult?

    /**
     * 탈퇴하지 않은 회원 행에 공유 잠금을 걸고 `true`를 반환합니다. 회원이 없거나 탈퇴했으면 `false`입니다.
     *
     * [withdrawIfActive]의 잠금과 충돌하므로, 탈퇴와 겹치면 탈퇴가 커밋된 뒤의 상태로 판단하고 반대로 탈퇴는 이 트랜잭션이 끝날 때까지 기다립니다.
     * 트랜잭션: 호출하는 UseCase의 트랜잭션이 필요하며, 잠금은 그 트랜잭션이 끝날 때 풀립니다.
     */
    fun lockIfNotWithdrawn(memberId: Long): Boolean

    /** 탈퇴 사유를 회원 ID 없이 저장합니다. 트랜잭션은 호출하는 UseCase가 엽니다. */
    fun saveWithdrawalReasons(reasons: List<WithdrawalReason>)

    /** 탈퇴 날짜가 [cutoff]보다 앞선 탈퇴 사유를 지우고 지운 건수를 반환합니다. 트랜잭션은 호출하는 UseCase가 엽니다. */
    fun deleteWithdrawalReasonsWithdrawnBefore(cutoff: LocalDate): Int
}
