# 0031. 정산의 `created_at`은 발행할 때 기록하고 준비 시작 시각은 따로 보존하지 않는다

2026-12-02, Juvvonk

## 배경

공통 `BaseEntity`는 저장할 때 `created_at`을 채워, 준비 단계(`DRAFT`)의 정산에도 발행 시각이 생긴다.

## 결정

정산 Entity는 공통 `BaseEntity`를 상속하지 않고 `created_at`을 발행할 때 기록한다. `updated_at`은 Auditing으로 기록한다. 준비를 시작한 시각은 따로 보존하지 않는다.

## 근거

- 시작 시각은 만료 시각에서 10분을 빼면 알 수 있고, 업무에서 쓰는 곳이 없다.
- 정산 전용 Auditing을 두는 안은 설정이 하나 더 늘어 채택하지 않았다.
- 출처: [Issue #102](https://github.com/JECT-Study/Billit-5th-Docs/issues/102)

## 감수하는 점

정산만 `BaseEntity`와 다른 매핑을 따로 둔다.
