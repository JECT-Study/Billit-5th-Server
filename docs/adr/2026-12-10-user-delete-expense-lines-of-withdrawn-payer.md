# 탈퇴 회원이 결제한 정산 지출은 부담액까지 함께 지운다

대체됨: 2026-12-23-settlement-store-result-on-confirm.md

2026-12-10, ghdtjdwn

## 배경

정산을 확정하면 결제자와 부담액이 정산서 스냅샷(`settlement_expense`, `settlement_expense_share`)에 복사된다. 탈퇴 회원의 기록을 지울 때 스냅샷에 어디까지 적용할지 정해야 했다.

## 결정

탈퇴 회원의 `settlement_expense_share` 행을 지우고, 탈퇴 회원이 결제한 `settlement_expense` 행은 그 지출의 부담액 행과 함께 지운다.

## 근거

- 결제자 연결만 지우면 결제자 없는 지출 줄이 남아 정산서에 표시할 수 없다.
- 응답에서만 숨기면 탈퇴 회원의 금액이 DB에 남는다.
- 출처: [Issue #190](https://github.com/JECT-Study/Billit-5th-Docs/issues/190)
- 설계서: [회원과 탈퇴](../design/user.md#회원과-탈퇴)

## 감수하는 점

탈퇴 회원이 결제한 지출의 다른 참여자 부담액도 정산서에서 사라진다.
