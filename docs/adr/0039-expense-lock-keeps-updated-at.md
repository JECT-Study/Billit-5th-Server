# 0039. 수정 잠금만 바꾸는 갱신은 `updated_at`을 바꾸지 않는다

2026-12-09, Juvvonk, ghdtjdwn

## 배경

지출 수정 잠금의 획득, 연장과 해제는 지출 행의 잠금 컬럼을 바꾼다. 이때 `updated_at`을 함께 바꿀지 정해야 했다.

## 결정

잠금 컬럼만 바꾸는 획득, 연장과 해제에서는 `updated_at`을 바꾸지 않는다.

## 근거

- `updated_at`은 지출 내용이 바뀐 시각이어야 한다. 수정 화면에 들어갔다 나오기만 해도 시각이 바뀌면 실제 수정과 구분하지 못한다.
- 출처: [Issue #86](https://github.com/JECT-Study/Billit-5th-Docs/issues/86)

## 감수하는 점

잠금 갱신을 `updated_at`으로 추적할 수 없다.
