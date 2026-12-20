# 자동 저장은 결제일 기준 기본 환율과 같으면 저장하지 않는다

2026-11-30, sangcci

## 배경

[exchange-rate-autosave-from-expense](2026-11-30-exchange-rate-autosave-from-expense.md)의 자동 저장이 어떤 기록과 비교해 중복을 걸러낼지 정해야 했다. 전체 최근 기록과 비교하면 다른 결제일의 기록과 환율이 같을 때 방금 쓴 환율이 그 결제일의 기본 환율이 되지 않는다.

## 결정

지출의 결제일 기준 기본 환율과 환율이 같으면 저장하지 않고, 다르면 저장한다. 기본 환율은 [exchange-rate-default-by-paid-date](2026-11-30-exchange-rate-default-by-paid-date.md)의 기준으로 정한다.

## 근거

- 직접 입력한 환율이 그 결제일의 다음 기본 환율이 되게 한다.
- 결제일마다 같은 환율이 쌓이지 않게 한다는 기존 의도는, 기록이 없는 결제일에 전체 최근 기록과 비교하는 것으로 유지한다.
- 출처: [Issue #157](https://github.com/JECT-Study/Billit-5th-Docs/issues/157)

## 감수하는 점

결제일마다 비교 대상이 달라져 자동 저장 여부를 예측하기 어렵다.
