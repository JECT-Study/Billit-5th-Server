package com.ject.module.settlement.presentation

/**
 * API의 정산 방식입니다. `KRW_UNIFIED`는 원화 통합, `BY_CURRENCY`는 결제 통화별 정산입니다.
 *
 * DB enum `settlement_method`는 원화 통합을 `SINGLE_CURRENCY`로 저장하므로, 상수 이름이 API 값인 이 enum을 따로 두고 Controller에서
 * [com.ject.module.settlement.domain.SettlementMethod]와 바꿉니다.
 */
enum class SettlementMethodType {
    KRW_UNIFIED,
    BY_CURRENCY,
}
