package com.ject.module.member.presentation

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.member.usecase.WithdrawMemberUseCase
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.stereotype.Component

/**
 * DB를 백업으로 되돌려 되살아난 탈퇴 회원을 서버가 켜질 때 다시 탈퇴 처리합니다.
 *
 * 대상은 `app.member.rewithdraw-member-ids`에서 정하며 비어 있으면 아무 일도 하지 않습니다.
 * 이미 탈퇴한 회원, 없는 회원과 가입 중(`PENDING`) 회원은 건너뛰고 경고 로그를 남겨 운영자가 확인하게 합니다. 서버가 다시 켜져도 결과는 같습니다. 그 밖의 실패는 기동을 멈춰, 탈퇴하지 못한 회원을 남긴 채 서비스하지 않게 합니다.
 */
@Component
class RestoredMemberWithdrawalRunner(
    private val withdrawMemberUseCase: WithdrawMemberUseCase,
    @Value("\${app.member.rewithdraw-member-ids}") private val memberIds: List<Long>,
) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        memberIds.forEach { memberId ->
            try {
                withdrawMemberUseCase.withdraw(memberId, emptySet(), null)
            } catch (exception: BusinessException) {
                if (exception.errorCode != CommonErrorCode.UNAUTHORIZED) throw exception
                log.warn { "event=restored_member_withdrawal_skipped memberId=$memberId" }
            }
        }
    }

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
