package com.ject.module.member.domain

import java.time.Instant

/** 가입 절차와 가입 뒤 선택 동의의 약관 조회와 동의 이력의 조회·저장·삭제를 담당합니다. 회원 행의 조회와 변경은 [MemberRepository]가 담당합니다. */
interface MemberRegistrationRepository {
    /**
     * 가입할 때 동의받는 약관([PolicyType.SIGNUP_TYPES])의 현재 버전을 약관 종류 선언 순서로 반환합니다.
     *
     * 현재 버전은 종류별로 시행 시각이 [now] 이전인 버전 중 시행 시각이 가장 늦은 것입니다. 시행 시각이 같으면 나중에 등록한 버전입니다. 시행 중인 버전이 없는 종류는 결과에 없습니다.
     */
    fun findCurrentSignupPolicies(now: Instant): List<Policy>

    /** 종류가 [type]인 약관의 현재 버전을 반환합니다. 현재 버전의 기준은 [findCurrentSignupPolicies]와 같고, 시행 중인 버전이 없으면 `null`입니다. */
    fun findCurrentPolicy(
        type: PolicyType,
        now: Instant,
    ): Policy?

    /**
     * 회원의 [types] 약관 종류별 가장 최근 동의 이력의 동의 여부를 반환합니다. 약관 버전은 구분하지 않고, 동의 이력이 없는 종류는 결과에 없습니다.
     *
     * 가장 최근은 `created_at`이 가장 늦은 이력이며 같으면 나중에 저장한 이력입니다. 같은 회원의 동시 변경이 같은 현재 값을 읽지 않도록 호출하는 쪽이 회원 행을 잠근 트랜잭션 안에서 호출합니다.
     */
    fun findLatestAgreements(
        memberId: Long,
        types: Collection<PolicyType>,
    ): Map<PolicyType, Boolean>

    /** 동의 이력을 저장합니다. 트랜잭션은 호출하는 UseCase가 엽니다. */
    fun saveConsents(consents: List<MemberConsent>)

    /** 탈퇴 시각이 [cutoff]와 같거나 앞선 회원의 동의 이력을 지우고 지운 건수를 반환합니다. 트랜잭션은 호출하는 UseCase가 엽니다. */
    fun deleteConsentsOfMembersWithdrawnAtOrBefore(cutoff: Instant): Int
}
