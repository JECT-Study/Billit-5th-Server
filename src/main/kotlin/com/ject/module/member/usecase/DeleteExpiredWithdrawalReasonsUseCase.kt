package com.ject.module.member.usecase

import com.ject.module.member.domain.MemberRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Period
import java.time.ZoneId

/**
 * 한국 시간 기준 탈퇴 날짜로부터 90일이 지난 탈퇴 사유를 지웁니다.
 *
 * 탈퇴 사유에는 탈퇴 시각이 없고 날짜만 있어 날짜로 판단합니다. 탈퇴 날짜가 오늘의 90일 전 날짜보다 앞선 행만 지우므로, 탈퇴 날짜가 오늘의 90일 전 날짜와 같은 행은 다음 날 배치가 지웁니다.
 */
@Service
class DeleteExpiredWithdrawalReasonsUseCase(
    private val memberRepository: MemberRepository,
    private val clock: Clock,
) {
    @Transactional
    fun delete() {
        val cutoff =
            clock
                .instant()
                .atZone(SEOUL)
                .toLocalDate()
                .minus(RETENTION)
        val deletedCount = memberRepository.deleteWithdrawalReasonsWithdrawnBefore(cutoff)
        log.info { "event=withdrawal_reason_expired_deleted deletedCount=$deletedCount cutoff=$cutoff" }
    }

    companion object {
        val RETENTION: Period = Period.ofDays(90)
        private val SEOUL = ZoneId.of("Asia/Seoul")
        private val log = KotlinLogging.logger {}
    }
}
