package com.ject.module.expense.implement

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.CreateExpenseCommand
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.expense.domain.RateSource
import com.ject.module.expense.domain.SplitType
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.math.BigDecimal
import java.time.LocalDate

class ExpenseRateSnapshotValidatorTest :
    FunSpec({
        val validator = ExpenseRateSnapshotValidator()
        val paidDate = LocalDate.parse("2026-11-10")

        test("AUTO 외화 지출은 제공 기관과 기준일이 있고 기준일이 결제일 당일부터 7일 전까지이면 통과한다") {
            // given
            val sameDay = command(RateSource.AUTO, ExpenseCurrency.USD, "ECB", paidDate)
            val sevenDaysBefore = command(RateSource.AUTO, ExpenseCurrency.USD, "ECB", paidDate.minusDays(7))

            // when, then
            shouldNotThrowAny {
                validator.validate(sameDay)
                validator.validate(sevenDaysBefore)
            }
        }

        test("MANUAL 지출과 AUTO 원화 지출은 제공 기관과 기준일이 없어야 통과한다") {
            // given
            val manual = command(RateSource.MANUAL, ExpenseCurrency.USD, null, null)
            val autoKrw = command(RateSource.AUTO, ExpenseCurrency.KRW, null, null)

            // when, then
            shouldNotThrowAny {
                validator.validate(manual)
                validator.validate(autoKrw)
            }
        }

        test("제공 기관과 기준일이 조건에 맞지 않으면 400 COMMON_INVALID_REQUEST로 거절한다") {
            // given
            val invalid =
                mapOf(
                    "AUTO 외화인데 제공 기관 없음" to command(RateSource.AUTO, ExpenseCurrency.USD, null, paidDate),
                    "AUTO 외화인데 기준일 없음" to command(RateSource.AUTO, ExpenseCurrency.USD, "ECB", null),
                    "결제일보다 늦은 기준일" to command(RateSource.AUTO, ExpenseCurrency.USD, "ECB", paidDate.plusDays(1)),
                    "결제일보다 8일 이른 기준일" to command(RateSource.AUTO, ExpenseCurrency.USD, "ECB", paidDate.minusDays(8)),
                    "MANUAL인데 제공 기관 있음" to command(RateSource.MANUAL, ExpenseCurrency.USD, "ECB", null),
                    "MANUAL인데 기준일 있음" to command(RateSource.MANUAL, ExpenseCurrency.USD, null, paidDate),
                    "AUTO 원화인데 제공 기관 있음" to command(RateSource.AUTO, ExpenseCurrency.KRW, "ECB", null),
                    "AUTO 원화인데 기준일 있음" to command(RateSource.AUTO, ExpenseCurrency.KRW, null, paidDate),
                )

            // when, then
            assertSoftly {
                invalid.forEach { (case, command) ->
                    val failure = shouldThrow<BusinessException> { validator.validate(command) }
                    "$case: ${failure.errorCode}" shouldBe "$case: ${CommonErrorCode.INVALID_REQUEST}"
                }
            }
        }
    }) {
    private companion object {
        fun command(
            source: RateSource,
            currency: ExpenseCurrency,
            provider: String?,
            baseDate: LocalDate?,
        ): CreateExpenseCommand =
            CreateExpenseCommand(
                name = "식사",
                splitType = SplitType.EQUAL,
                currency = currency,
                paidDate = LocalDate.parse("2026-11-10"),
                paymentMethod = PaymentMethod.CARD,
                payerTripMemberId = 1L,
                originalAmount = BigDecimal("10.00"),
                discountAmount = BigDecimal("0.00"),
                exchangeRate = BigDecimal("1.00"),
                exchangeRateSource = source,
                exchangeRateProvider = provider,
                exchangeRateBaseDate = baseDate,
                tripMemberIds = listOf(1L),
                items = null,
            )
    }
}
