package com.ject.module.member.usecase

import com.ject.module.member.domain.MemberRegistrationRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Period
import java.time.ZoneId

/** 한국 시간 기준으로 탈퇴 시각이 1년 이상 지난 회원의 약관 동의 기록을 지웁니다. */
@Service
class DeleteExpiredWithdrawnConsentsUseCase(
    private val memberRegistrationRepository: MemberRegistrationRepository,
    private val clock: Clock,
) {
    @Transactional
    fun delete() {
        val cutoff =
            clock
                .instant()
                .atZone(ZoneId.of("Asia/Seoul"))
                .minus(RETENTION)
                .toInstant()
        val deletedCount = memberRegistrationRepository.deleteConsentsOfMembersWithdrawnAtOrBefore(cutoff)
        log.info { "event=withdrawn_member_consent_expired_deleted deletedCount=$deletedCount cutoff=$cutoff" }
    }

    companion object {
        val RETENTION: Period = Period.ofYears(1)
        private val log = KotlinLogging.logger {}
    }
}
