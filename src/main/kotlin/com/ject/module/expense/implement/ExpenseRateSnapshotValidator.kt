package com.ject.module.expense.implement

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.CreateExpenseCommand
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.RateSource
import org.springframework.stereotype.Component

/**
 * 지출에 보존할 자동 환율의 제공 기관과 기준일 입력이 맞는지 확인합니다. 지출 생성과 수정이 같은 기준을 씁니다. DB를 읽거나 쓰지 않습니다.
 *
 * 환율은 고시 환율과 대조하지 않고, 제공 기관의 값도 검증하지 않습니다. 요청의 값을 그대로 저장하기 위한 형식과 범위만 확인하며, 어긋나면 400입니다.
 */
@Component
class ExpenseRateSnapshotValidator {
    /**
     * 1. 외화 지출의 환율 출처가 `AUTO`이면 제공 기관과 기준일이 모두 있어야 합니다.
     * 2. 환율 출처가 `MANUAL`이거나 원화 지출이면 제공 기관과 기준일을 보낼 수 없습니다.
     * 3. 기준일은 결제일보다 늦거나 결제일보다 7일을 넘게 이르면 안 됩니다.
     *
     * 제공 기관이 공백뿐이거나 50자를 넘는지는 요청의 형식 검증이 확인합니다.
     */
    fun validate(command: CreateExpenseCommand) {
        val provider = command.exchangeRateProvider
        val baseDate = command.exchangeRateBaseDate
        val isAutoForeign = command.exchangeRateSource == RateSource.AUTO && command.currency != ExpenseCurrency.KRW
        val isValid =
            if (isAutoForeign) {
                provider != null && baseDate != null &&
                    !baseDate.isAfter(command.paidDate) &&
                    !baseDate.isBefore(command.paidDate.minusDays(BASE_DATE_MAX_DAYS_BEFORE_PAID_DATE))
            } else {
                provider == null && baseDate == null
            }
        if (!isValid) {
            throw BusinessException(CommonErrorCode.INVALID_REQUEST)
        }
    }

    companion object {
        /** 기준일이 결제일보다 이를 수 있는 최대 일수입니다. 휴장일에는 직전 영업일의 환율을 씁니다. */
        private const val BASE_DATE_MAX_DAYS_BEFORE_PAID_DATE = 7L
    }
}
