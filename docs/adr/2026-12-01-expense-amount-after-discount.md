# 지출의 총금액은 할인 후 결제 금액으로 받고 할인 전 총액은 서버가 계산한다

2026-12-01, Juvvonk

## 배경

지출 요청이 받던 총금액은 할인 전 총액이었는데, 영수증에는 할인 후 결제 금액이 항상 찍혀 있다.

## 결정

지출 요청과 영수증 인식 응답의 총금액 `amount`를 할인 후 결제 금액으로 하고, 서버가 할인 전 총액을 계산해 `expense.original_amount`에 저장한다. 전체 1/N은 `amount + discountAmount`, 품목별은 `amount + 상품 할인 합계 + discountAmount`로 계산한다.

## 근거

- 프론트가 PM 의견에 따라 총금액을 할인 후 결제 금액으로 정했다(12/1 디스코드 확정).
- 실제 영수증 8종 중 할인 전 총액이 그대로 찍힌 것은 1종뿐이었다. 8종을 고른 기준은 확인하지 못했다.
- 출처: [Docs PR #160](https://github.com/JECT-Study/Billit-5th-Docs/pull/160)

## 감수하는 점

[expense-server-computes-shares](2026-11-30-expense-server-computes-shares.md)에서 정한 서버의 최종 결제액 계산과 검증 방식이 바뀐다. 품목별 지출에서 할인이 커서 예전에 `COMMON_INVALID_REQUEST`였던 입력 일부가 `EXPENSE_AMOUNT_MISMATCH`로 바뀐다.
