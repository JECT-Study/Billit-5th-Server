package com.ject.module.member.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.member.domain.ConsentSource
import com.ject.module.member.domain.MemberConsent
import com.ject.module.member.domain.MemberRegistrationRepository
import com.ject.module.member.domain.MemberRepository
import com.ject.module.member.domain.OptionalConsentsResult
import com.ject.module.member.domain.PolicyType
import com.ject.module.member.domain.UpdateOptionalConsentsCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 회원의 선택 동의를 철회하거나 다시 동의합니다. 요청하지 않은 항목은 유지합니다.
 *
 * 동의 이력은 고치지 않고 값이 바뀔 때마다 추가하며, 현재 동의 여부는 항목의 가장 최근 이력입니다.
 * 같은 회원의 동시 변경이 같은 현재 값을 읽고 이력을 중복해서 추가하지 않도록 회원 행을 먼저 잠급니다. 탈퇴도 회원 행을 먼저 잠그므로 탈퇴한 뒤에는 이력이 생기지 않습니다.
 */
@Service
class UpdateOptionalConsentsUseCase(
    private val memberRepository: MemberRepository,
    private val memberRegistrationRepository: MemberRegistrationRepository,
    private val clock: Clock,
) {
    /**
     * 1. 가입을 마친 회원 행을 잠급니다. 회원이 없거나 탈퇴했으면 401입니다.
     * 2. 항목의 현재 동의 여부와 다른 값을 요청한 항목마다 현재 약관에 `SETTINGS` 경로의 동의 이력을 추가합니다. 현재 약관이 없으면 예외를 던져 모두 롤백합니다.
     * 3. 국외 이전 동의가 바뀌면 영수증 인식이 확인하는 회원의 동의 시각도 같은 값으로 맞춥니다.
     *
     * 모든 항목을 생략하면 아무것도 바꾸지 않고 현재 값을 반환합니다.
     */
    @Transactional
    fun update(
        memberId: Long,
        command: UpdateOptionalConsentsCommand,
    ): OptionalConsentsResult {
        memberRepository.findActiveMemberForUpdate(memberId) ?: throw BusinessException(CommonErrorCode.UNAUTHORIZED)
        val current = memberRegistrationRepository.findLatestAgreements(memberId, PolicyType.OPTIONAL_TYPES)
        val changes = command.requested().filter { (type, agreed) -> (current[type] == true) != agreed }
        if (changes.isEmpty()) {
            return OptionalConsentsResult.from(current)
        }

        val now = clock.instant()
        val consents =
            changes.map { (type, agreed) ->
                val policy =
                    checkNotNull(memberRegistrationRepository.findCurrentPolicy(type, now)) {
                        "현재 $type 약관이 없어 동의를 바꿀 수 없습니다."
                    }
                MemberConsent(
                    memberId = memberId,
                    policyId = checkNotNull(policy.id),
                    channel = null,
                    agreed = agreed,
                    source = ConsentSource.SETTINGS,
                    platform = checkNotNull(command.platform),
                    appVersion = command.appVersion,
                )
            }
        memberRegistrationRepository.saveConsents(consents)
        changes[PolicyType.OCR]?.let { memberRepository.changeOcrAgreedAt(memberId, if (it) now else null) }
        return OptionalConsentsResult.from(current + changes)
    }
}
