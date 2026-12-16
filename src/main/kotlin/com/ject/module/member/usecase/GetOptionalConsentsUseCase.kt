package com.ject.module.member.usecase

import com.ject.module.member.domain.MemberRegistrationRepository
import com.ject.module.member.domain.OptionalConsentsResult
import com.ject.module.member.domain.PolicyType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 회원의 선택 동의 세 항목의 현재 동의 여부를 조회합니다. 항목마다 가장 최근 동의 이력을 따르고, 이력이 없으면 동의하지 않은 것으로 봅니다. */
@Service
class GetOptionalConsentsUseCase(
    private val memberRegistrationRepository: MemberRegistrationRepository,
) {
    @Transactional(readOnly = true)
    fun get(memberId: Long): OptionalConsentsResult =
        OptionalConsentsResult.from(memberRegistrationRepository.findLatestAgreements(memberId, PolicyType.OPTIONAL_TYPES))
}
