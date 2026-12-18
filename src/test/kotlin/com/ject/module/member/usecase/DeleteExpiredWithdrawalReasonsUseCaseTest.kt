package com.ject.module.member.usecase

import com.ject.support.IntegrationTestSupport
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.convention.TestBean
import java.sql.Date
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class DeleteExpiredWithdrawalReasonsUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var deleteExpiredWithdrawalReasonsUseCase: DeleteExpiredWithdrawalReasonsUseCase

    @TestBean(methodName = "fixedClock")
    private lateinit var clock: Clock

    private val reasonIds = mutableListOf<UUID>()

    init {
        afterEach {
            reasonIds.forEach { id -> jdbc.update("DELETE FROM withdrawal_reason WHERE id = ?", id) }
            reasonIds.clear()
        }

        test("탈퇴 날짜가 오늘의 90일 전 날짜보다 앞선 사유 행은 지운다") {
            // given
            val expired = insertReason(LocalDate.of(2026, 1, 1))

            // when
            deleteExpiredWithdrawalReasonsUseCase.delete()

            // then
            exists(expired) shouldBe false
        }

        test("탈퇴 날짜가 오늘의 90일 전 날짜와 같은 사유 행은 유지한다") {
            // given
            val atBoundary = insertReason(LocalDate.of(2026, 1, 2))

            // when
            deleteExpiredWithdrawalReasonsUseCase.delete()

            // then
            exists(atBoundary) shouldBe true
        }

        test("탈퇴 날짜가 오늘의 90일 전 날짜보다 늦은 사유 행은 유지한다") {
            // given
            val afterBoundary = insertReason(LocalDate.of(2026, 1, 3))
            val today = insertReason(LocalDate.of(2026, 4, 2))

            // when
            deleteExpiredWithdrawalReasonsUseCase.delete()

            // then
            exists(afterBoundary) shouldBe true
            exists(today) shouldBe true
        }

        test("같은 탈퇴의 사유 행이 여러 개이고 모두 기간이 지났으면 모두 지운다") {
            // given
            val withdrawalId = UUID.randomUUID()
            val first = insertReason(LocalDate.of(2025, 12, 20), withdrawalId)
            val second = insertReason(LocalDate.of(2025, 12, 20), withdrawalId)
            val third = insertReason(LocalDate.of(2025, 12, 20), withdrawalId)

            // when
            deleteExpiredWithdrawalReasonsUseCase.delete()

            // then
            listOf(first, second, third).map(::exists) shouldBe listOf(false, false, false)
        }

        test("UTC로는 전날인 시각에도 한국 날짜 기준으로 90일 경계를 판단한다") {
            // given
            // 고정 시각 2026-04-01T15:10Z는 UTC 날짜로는 4월 1일이고 한국 시간으로는 4월 2일 00:10이다.
            val deletedByKoreaDate = insertReason(LocalDate.of(2026, 1, 1))
            val keptByKoreaDate = insertReason(LocalDate.of(2026, 1, 2))

            // when
            deleteExpiredWithdrawalReasonsUseCase.delete()

            // then
            exists(deletedByKoreaDate) shouldBe false
            exists(keptByKoreaDate) shouldBe true
        }
    }

    private fun exists(id: UUID): Boolean =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM withdrawal_reason WHERE id = ?", Int::class.java, id)) == 1

    private fun insertReason(
        withdrawnOn: LocalDate,
        withdrawalId: UUID = UUID.randomUUID(),
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO withdrawal_reason (id, withdrawal_id, reason, withdrawn_on) " +
                "VALUES (?, ?, CAST('NO_FEATURE' AS withdrawal_reason_type), ?)",
            id,
            withdrawalId,
            Date.valueOf(withdrawnOn),
        )
        reasonIds.add(id)
        return id
    }

    companion object {
        @JvmStatic
        fun fixedClock(): Clock = Clock.fixed(Instant.parse("2026-04-01T15:10:00Z"), ZoneOffset.UTC)
    }
}
