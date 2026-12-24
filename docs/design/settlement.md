# 정산 설계서

## 개요

이 설계서는 정산 준비 잠금, 지출 수정 잠금과의 경합, 잔액과 송금 관계 계산, 정산 발행, 수령 확인, 취소와 정산서 조회를 다룬다.
지출 수정 잠금과 지출의 저장 구조는 [지출 설계서](expense.md)를 따른다.
업무 규칙은 [정산 정책서](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/settlement.md)와 [탈퇴 후 공동 기록](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/user.md#공동-기록과-미완료-정산)을 따른다.

## 정산 준비 잠금

관리자가 정산할 지출을 고르면 서버는 준비(`DRAFT`) 정산을 만든다.
서버는 선택한 지출 전체의 `expense.settlement_id`에 그 정산을 기록해 지출을 점유한다.

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `settlement.trip_id` | `BIGINT` | NOT NULL, FK `trip.id` | 정산의 여행 |
| `settlement.status` | `settlement_status` | NOT NULL | 정산 상태. `DRAFT`, `IN_PROGRESS`, `COMPLETED`, `CANCELED` 중 하나 |
| `settlement.preparation_lock_owner_trip_member_id` | `BIGINT` | NULL, FK `trip_member.id` | 준비를 시작한 관리자. NULL이면 준비 잠금이 없음 |
| `settlement.preparation_lock_token` | `UUID` | NULL | 준비 잠금 토큰. 준비를 시작할 때마다 새로 발급하며, NULL이면 준비 잠금이 없음 |
| `settlement.preparation_lock_expires_at` | `TIMESTAMPTZ` | NULL | 준비 잠금 만료 시각. NULL이면 준비 잠금이 없음 |
| `settlement.deleted_at` | `TIMESTAMPTZ` | NULL | 만료되거나 정상 이탈한 준비 정산의 논리 삭제 시각. NULL이면 삭제하지 않은 정산 |

- 서버는 준비 잠금의 만료 시각과 토큰을 `settlement`에 저장한다.
- 서버는 지출에 점유한 정산의 `settlement_id`만 저장한다.
- 서버는 정산 준비를 연장할 때 지출마다 만료 시각을 갱신하지 않고 정산 행 한 곳만 갱신한다.
- `status = DRAFT`이고 `deleted_at`에 값이 있는 행은 발행 전에 폐기한 준비 정산이다. 서버는 이 행을 `CANCELED`로 바꾸거나 정산 취소 목록에 넣지 않는다.

### 처리 흐름

다음은 정산 준비의 시작, 연장과 정상 이탈의 호출 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: POST /api/v1/trips/{tripId}/settlements
    Server->>DB: BEGIN
    Server->>DB: DRAFT 정산 저장
    Server->>DB: 조건부 UPDATE로 선택한 지출 점유
    alt 확보한 지출 수가 선택한 지출 수와 같음
        Server->>DB: COMMIT
        Server-->>App: 정산 준비 성공
    else 하나라도 확보하지 못함
        Server->>DB: ROLLBACK
        Server-->>App: 정산 준비 불가
    end
    App->>Server: PATCH /api/v1/trips/{tripId}/settlements/{settlementId}/preparation-lock
    Server->>DB: 미삭제 DRAFT, 토큰과 미만료 조건으로 만료 시각 연장
    Server-->>App: 연장 결과
    App->>Server: DELETE /api/v1/trips/{tripId}/settlements/{settlementId}/preparation
    Server->>DB: 정산 행 SELECT FOR NO KEY UPDATE
    Server->>DB: 지출 점유 해제와 deleted_at 기록
    Server-->>App: 준비 종료
```

- 앱은 선택한 지출의 ID 목록을 보낸다. 전체 선택도 선택한 지출의 ID를 모두 보낸다.
- 서버는 ID 목록에 중복이 있으면 중복을 제거한 ID 집합으로 검증과 잠금을 실행한다.
- 서버는 요청에 담긴 ID만 대상으로 삼는다. 이유: [ADR settlement-select-by-expense-ids](../adr/2026-12-20-settlement-select-by-expense-ids.md)
- 실제로 점유한 대상은 정산 준비 응답의 `expenseIds`로 확인한다.
- 서버는 선택한 지출 중 한 건이라도 수정 중이면 정산 준비 전체를 거절한다. 이유: [ADR settlement-select-by-expense-ids](../adr/2026-12-20-settlement-select-by-expense-ids.md)
- 서버는 정산 준비에 포함하지 못한 지출의 요청 내 위치와 이유를 응답의 `errors`에 담는다.
- 한 번의 정산 준비에는 중복을 제거한 지출을 512건까지 넣는다. 이유: [ADR settlement-max-512-expenses](../adr/2026-12-02-settlement-max-512-expenses.md)
- 서버는 선택한 지출의 금액과 품목으로 정산 준비 시점의 최신 저장값을 쓴다. 대상 ID를 유지하는 것은 과거 금액과 품목을 쓰는 스냅샷이 아니다.
- 선택한 뒤 지출 내용이 바뀌어도 서버는 회원에게 재확인을 요구하지 않는다.
- 서버는 `DRAFT`를 만들 때 `created_at`을 NULL로 둔다.
- 서버는 `DRAFT`를 만들 때 준비 만료 시각을 시작 시각에서 10분 뒤로 기록하고 초 단위로 내린다. 이유: [ADR settlement-preparation-10min-expiry](../adr/2026-12-09-settlement-preparation-10min-expiry.md)
- 정상 이탈의 처리 순서는 [만료된 정산 준비 정리](#만료된-정산-준비-정리)와 같다.
- 정상 이탈에서 서버는 만료 조건 대신 요청자의 준비 소유권과 토큰을 검증한다.
- 서버는 발행한 정산을 정상 이탈 경로로 논리 삭제하지 않는다.

### 쿼리

서버는 아래 쿼리를 `DRAFT` 저장과 같은 트랜잭션에서 실행한다.
`:expense_ids`에는 중복을 제거한 ID 목록을 바인딩한다.
다음 쿼리는 선택한 지출 중 정산 점유와 유효한 수정 잠금이 없는 지출을 정산에 점유시킨다.

```sql
-- 선택한 지출 일괄 점유
UPDATE expense
SET settlement_id = :settlement_id,
    edit_lock_owner_trip_member_id = NULL,
    edit_lock_token = NULL,
    edit_lock_expires_at = NULL
WHERE id IN (
      SELECT id
      FROM expense
      WHERE id IN (:expense_ids)
      ORDER BY id
      FOR UPDATE
  )
  AND trip_id = :trip_id
  AND deleted_at IS NULL
  AND settlement_id IS NULL
  AND (
      edit_lock_expires_at IS NULL
      OR edit_lock_expires_at <= :now
  );
```

이 쿼리는 만료된 수정 잠금의 값을 정산 점유와 함께 비운다.
서버는 갱신한 행 수가 선택한 지출 수보다 적으면 아래 쿼리로 점유하지 못한 이유를 조회한 뒤 트랜잭션을 롤백한다.
하위 쿼리는 지출 ID 오름차순으로 행 잠금을 얻어, 겹치는 지출을 점유하는 두 요청이 교착 상태에 빠지지 않게 한다. 이유: [ADR settlement-lock-order](../adr/2026-12-09-settlement-lock-order.md)
행 잠금을 기다린 뒤에는 PostgreSQL이 갱신된 행으로 바깥 조건을 다시 판단한다.

서버는 점유 UPDATE와 같은 트랜잭션에서 아래 쿼리를 실행한다.
다음 쿼리는 선택한 지출의 삭제 여부, 점유한 정산과 수정 잠금 만료 시각을 조회한다.
서버는 이 정산이 점유하지 못한 지출을 아래 순서로 분류해 `errors`의 이유로 쓴다.
이 정산이 점유한 지출은 이유가 없다.

1. 조회 결과에 없거나 `deleted_at`이 채워져 있으면 없거나 삭제됨
2. `settlement_id`가 다른 정산이면 다른 정산에 포함
3. `edit_lock_expires_at`이 `:now`보다 뒤이면 수정 중

```sql
-- 선택한 지출의 상태 조회
SELECT id, deleted_at, settlement_id, edit_lock_expires_at
FROM expense
WHERE id IN (:expense_ids)
  AND trip_id = :trip_id
ORDER BY id;
```

서버는 관리자 권한과 준비 소유권을 검증한 뒤 아래 쿼리를 단독 트랜잭션에서 실행한다.
다음 쿼리는 토큰이 맞고 만료되지 않은 준비 정산의 만료 시각을 늘린다.

```sql
-- 준비 잠금 연장
UPDATE settlement
SET preparation_lock_expires_at = GREATEST(preparation_lock_expires_at, :expires_at)
WHERE id = :settlement_id
  AND trip_id = :trip_id
  AND deleted_at IS NULL
  AND status = 'DRAFT'
  AND preparation_lock_token = :token
  AND preparation_lock_expires_at > :now
RETURNING id, preparation_lock_expires_at;
```

### 트랜잭션과 동시성

- 서버는 `DRAFT` 저장과 선택한 지출의 점유를 한 트랜잭션에서 실행한다.
- 서버는 점유 UPDATE가 반환한 지출 수를 중복을 제거한 선택 지출 수와 비교한다.
- 서버는 `:now`와 `:expires_at`을 앱의 입력이 아니라 서버 시각으로 계산한다.
- 정산 준비 시작은 점유 UPDATE 직전에 서버 시각을 한 번 구하고, 행 잠금을 기다린 뒤에는 바뀐 행으로 조건만 다시 판단한다.
- 서버가 정산 행을 `FOR NO KEY UPDATE`로 잠그면 같은 정산 행을 잠그려는 다른 요청은 앞선 트랜잭션이 끝날 때까지 기다린다.
- `FOR NO KEY UPDATE`는 정산을 가리키는 외래 키 확인(`FOR KEY SHARE`)을 막지 않는다.
- 준비 연장, 준비 취소와 만료 정리는 정산 행을 잠근 뒤의 서버 시각으로 판단한다. 이유: [ADR settlement-time-after-lock](../adr/2026-12-09-settlement-time-after-lock.md)
- 서버는 활성 정산의 조회, 이어받기, 연장과 발행에 `deleted_at IS NULL` 조건을 직접 쓴다. 전역 필터가 자동으로 제외한다고 가정하지 않는다.

### 실패 처리

- 반환한 지출 수가 선택한 지출 수보다 적으면 서버는 `DRAFT` 저장과 일부 지출의 점유를 모두 롤백한다.
- 일부 지출을 확보하지 못해도 서버는 다른 작업의 수정 잠금을 해제하지 않는다.
- 확보하지 못한 지출이 있으면 서버는 지출마다 `errors`에 `expenseIds[<위치>]` 형식으로 요청 안의 위치와 이유(수정 중, 다른 정산에 포함, 없거나 삭제됨)를 담아 `409`로 거절한다.
- 같은 ID가 요청에 여러 번 있으면 서버는 그 ID의 위치마다 `errors`에 담는다.
- 서버는 점유를 시도한 뒤 이유를 별도로 조회하므로, 그 사이 지출 상태가 바뀌면 `errors`를 null로 두거나 일부만 담고 `409`로 거절한다. 재시도하면 해결되고 행 잠금을 늘리면 잠금 순서의 부담이 커지므로 이유 조회에는 행 잠금을 걸지 않는다.
- 준비 잠금 연장의 갱신이 0건이면 서버는 기존 준비 작업의 연장을 거절한다.

다음은 일부 지출을 확보하지 못한 가상 예시다.

```text
1. 관리자가 지출 101, 102, 103으로 정산 900을 준비한다. 지출 102는 지훈이 수정 중이다.
   결과: 조건부 갱신은 101과 103만 반환한다. 서버는 정산 900의 저장과 두 지출의 점유를 롤백하고, 지훈의 수정 잠금을 유지한다.
   서버는 `409`의 `errors`에 요청의 두 번째 위치인 `expenseIds[1]`을 담는다.
```

### 검증

- 세 지출 중 한 건을 확보하지 못하면 서버는 `DRAFT`와 다른 지출의 점유를 모두 롤백하고 다른 회원의 수정 잠금을 유지한다.
- 선택한 지출 중 정산에 포함하지 못한 지출이 있으면 서버는 `409 SETTLEMENT_EXPENSE_UNAVAILABLE`로 거절하고 그 지출마다 요청 내 위치와 이유를 `errors`에 담는다.
- 점유를 시도한 직후 지출 상태가 바뀌어 이유를 찾지 못하면 서버는 `errors`를 null로 두거나 일부만 담고 `409`로 거절한다.
- 만료된 준비 토큰으로 연장하면 서버는 준비 작업을 되살리지 않는다.
- 논리 삭제한 `DRAFT`에 연장이나 발행을 요청하면 서버는 진행을 거절하고 기존 삭제 시각을 유지한다.

## 수정과 정산 준비의 경합

지출 수정 잠금과 정산 준비 잠금은 같은 `expense` 행을 두고 경합한다.
서버는 점유를 바꾸는 SQL의 `WHERE`에서 두 잠금의 조건을 함께 검사한다.

### 처리 흐름

두 잠금은 회원이 화면에서 작업하는 동안 DB 트랜잭션을 열어 두지 않고, 저장한 잠금 정보를 다음 요청에서 확인하는 [오프라인 선점 잠금](https://www.martinfowler.com/eaaCatalog/pessimisticOfflineLock.html)이다.
다음 표는 두 잠금의 차이다.

| 구분 | 지출 수정 잠금 | 정산 준비 잠금 |
| --- | --- | --- |
| 잠그는 범위 | 지출 한 건 | 선택한 지출 묶음 |
| 지출에 저장하는 정보 | 수정 소유자, 토큰, 만료 시각 | 점유한 정산의 `settlement_id` |
| 정산에 저장하는 정보 | 없음 | 준비 상태, 만료 시각, 토큰과 소유권 정보 |
| 시작 | 수정 잠금 획득 성공 | 선택한 지출 전체의 확보 성공 |
| 해제 | 수정 저장, 정상 이탈, 만료 뒤 교체 | 확정 전 이탈, 만료 정리 |

다음 표는 지출 상태에 따라 새 점유를 받는지 보여 준다.

| 현재 지출 상태 | 새 수정 잠금 | 새 정산 점유 |
| --- | --- | --- |
| 정산 점유 없음, 유효한 수정 잠금 없음 | 받음 | 받음 |
| 유효한 수정 잠금 있음 | 새 획득은 받지 않고 기존 작업의 연장만 받음 | 받지 않음 |
| `settlement_id` 있음 | 받지 않음 | 받지 않음 |

- 서버는 두 조건을 따로 조회한 뒤 무조건 갱신하지 않는다.
- `settlement_id`가 만료된 `DRAFT`를 가리켜도 서버는 바로 덮어쓰지 않고 [만료된 정산 준비 정리](#만료된-정산-준비-정리)를 거친 뒤 다시 획득을 시도한다.
- 정산을 확정한 뒤에도 서버는 `settlement_id`를 유지한다. 이때 `settlement_id`는 발행한 정산의 근거를 보호하며, 준비 만료로 풀지 않는다.
- 지출 수정, 삭제와 정산 진입의 모든 경로는 같은 점유 조건을 검사한다.

### 트랜잭션과 동시성

이 절의 동작은 PostgreSQL의 `READ COMMITTED` 격리 수준을 전제로 한다.

- 같은 지출을 갱신하는 트랜잭션이 이미 있으면 서버의 `UPDATE`는 앞선 트랜잭션이 끝날 때까지 기다린다.
- 앞선 변경이 커밋되면 서버는 갱신된 행으로 `WHERE` 조건을 다시 판단한다.
- 수정 잠금이 먼저 커밋되고 아직 유효하면 서버는 정산 준비의 점유에 실패하고 정산 준비 전체를 롤백한다.
- 정산 점유가 먼저 커밋되면 서버는 수정 잠금 획득에 실패한다.
- 먼저 실행한 쪽이 롤백되거나 점유가 만료되면 이후 요청은 다시 조건을 만족할 수 있다.
- 사전 조회에서 둘 다 가능하다고 판단했어도 서버는 최종 획득을 조건부 갱신의 결과로 판단한다.

### 검증

- 같은 지출에 수정 잠금과 정산 준비를 동시에 요청하면 서버는 둘 중 하나만 점유를 기록한다.
- 수정 저장과 새 정산 준비가 경합하면 서버는 수정의 지출과 종속 데이터 변경을 한 번에 반영하고 점유 조건을 유지한다.

## 만료된 정산 준비 정리

지출 획득이나 지출 삭제가 만료된 준비 정산의 점유 때문에 실패하면 서버는 그 정산의 행을 잠근다.
서버는 지출 점유 해제와 정산 논리 삭제를 원래 요청과 같은 트랜잭션에서 실행한다.
서버는 요청이 들어올 때만 정리하고 주기적으로 정리하는 스케줄러는 두지 않는다. 이유: [ADR settlement-no-expiry-scheduler](../adr/2026-12-02-settlement-no-expiry-scheduler.md)

### 처리 흐름

다음은 수정 잠금 획득이 만료된 준비 정산을 정리한 뒤 다시 시도하는 호출 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: 수정 잠금 획득 요청
    Server->>DB: 조건부 UPDATE expense
    DB-->>Server: 정산 점유가 있어 0건 갱신
    Server->>DB: 점유한 정산 SELECT FOR NO KEY UPDATE
    alt 미삭제 DRAFT이며 만료됨
        Server->>DB: 지출 settlement_id 해제
        Server->>DB: DRAFT의 deleted_at과 updated_at 기록
    end
    Server->>DB: 조건부 UPDATE expense 재시도
    Server->>DB: COMMIT
    Server-->>App: 획득 결과
```

- 서버는 `settlement_id`가 남았다는 이유만으로 지출을 계속 차단하지 않고, 가리키는 정산이 만료된 준비 정산인지 확인한다.
- 서버는 정산 행을 잠근 뒤에 현재 시각을 다시 확인한다.
- 지출 삭제는 만료된 준비를 정리한 뒤 같은 삭제 조건으로 한 번만 다시 시도한다. 이유: [ADR settlement-cleanup-before-expense-delete](../adr/2026-12-08-settlement-cleanup-before-expense-delete.md)
- 수정 잠금 획득은 정리 결과와 관계없이 한 번 더 시도한다. 같은 준비에 묶인 다른 지출의 요청이 먼저 정리했을 수 있기 때문이다.
- 정산 준비 시작은 점유하기 전에 그 여행의 만료된 준비를 먼저 정리하고 같은 트랜잭션에서 이어간다. 시작이 실패하면 정리도 롤백되며, 다음 요청이 다시 정리한다. 이유: [ADR settlement-cleanup-in-same-transaction](../adr/2026-12-02-settlement-cleanup-in-same-transaction.md)
- 정리 대상은 삭제되지 않았고 `status = DRAFT`이며 `preparation_lock_expires_at`이 현재 시각 이하인 정산이다.
- 서버는 정리한 정산 행을 지우지 않고 `deleted_at`을 기록한다.
- 서버는 논리 삭제를 이유로 FK를 끊거나 `expense.settlement_id`를 자동으로 비우지 않는다.
- 준비 단계에는 발행용 `transfer`와 `settlement_expense`가 없다.

### 쿼리

서버는 아래 쿼리의 결과와 이후 정리를 같은 트랜잭션과 연결에서 처리한다.
다음 쿼리는 삭제되지 않은 정산 행을 잠근다.

```sql
-- 정리할 정산 행 잠금
SELECT id, status, preparation_lock_expires_at
FROM settlement
WHERE id = :settlement_id
  AND trip_id = :trip_id
  AND deleted_at IS NULL
FOR NO KEY UPDATE;
```

서버는 아래 쿼리를 정산 행 잠금과 같은 트랜잭션에서 실행한다.
다음 쿼리는 정리할 정산을 가리키는 지출의 점유를 푼다.

```sql
-- 지출 점유 해제
UPDATE expense
SET settlement_id = NULL
WHERE settlement_id = :settlement_id
  AND trip_id = :trip_id
RETURNING id;
```

서버는 아래 쿼리를 앞의 두 쿼리와 같은 트랜잭션에서 실행한다.
다음 쿼리는 만료된 `DRAFT`를 논리 삭제한다.

```sql
-- 만료된 준비 정산 논리 삭제
UPDATE settlement
SET deleted_at = :now,
    updated_at = :now
WHERE id = :settlement_id
  AND trip_id = :trip_id
  AND deleted_at IS NULL
  AND status = 'DRAFT'
  AND preparation_lock_expires_at <= :now
RETURNING id;
```

정상 이탈에서는 서버가 마지막 쿼리의 만료 조건을 토큰 조건으로 바꾸고, `deleted_at IS NULL`과 `DRAFT` 조건은 유지한다.

### 트랜잭션과 동시성

- 서버는 정산 행 잠금, 지출 점유 해제와 정산 논리 삭제를 한 트랜잭션에서 실행한다.
- 발행, 연장과 만료 정리가 경합하면 서버는 정산 행 잠금을 얻은 뒤의 상태로 처리를 판단한다.
- 서버는 과거 조회 결과만 보고 발행한 정산을 논리 삭제하지 않는다.

### 실패 처리

- 정산이 이미 발행되었거나 다른 요청이 연장했으면 서버는 정리하지 않는다.
- 논리 삭제의 갱신이 0건이면 서버는 지출 점유 해제까지 롤백한다.
- 삭제된 정산을 가리키는 지출이 발견되면 서버는 정리 불일치로 기록한다.

정산 900의 준비 만료 시각이 14:05라고 가정한다.
다음은 앱을 종료한 뒤 수정 요청이 들어온 가상 예시다.

```text
1. 관리자가 앱을 강제 종료해 해제 요청이 오지 않는다.
   결과: 지출에 `settlement_id = 900`이 남는다.

2. 14:06에 지출 수정 요청이 들어온다.
   결과: 첫 수정 잠금 획득은 `settlement_id` 때문에 실패한다. 서버는 정산 900을 잠그고 만료된 `DRAFT`임을 확인한 뒤 지출 점유를 풀고 `deleted_at`을 기록한다. 이어서 수정 잠금 획득을 다시 시도한다.

3. 정산 900이 14:04에 이미 발행되었다.
   결과: 서버는 정산 900을 정리하지 않고 수정 잠금 획득은 실패한다.
```

### 검증

- 준비 연장과 만료 정리가 경합하면 서버는 잠금 뒤 다시 확인한 만료 상태에 따라 처리한다.
- 발행과 이탈이나 만료 정리가 경합하면 서버는 발행한 정산의 연결과 지출 점유를 해제하지 않는다.
- 만료 정산의 지출 점유를 해제한 뒤 논리 삭제가 실패하면 서버는 점유 해제까지 롤백한다.

## 정산 계산과 발행

서버는 참여자별 잔액으로 송금 관계를 계산한다.
정산을 확정하면 서버는 포함 지출의 스냅샷, 정산 총액, 참여자별 결제액과 부담액, 양수 금액의 송금 관계를 저장한다.
스냅샷은 정산서에 보여 줄 지출과 부담액을 확정할 때의 값으로 복사한 기록이다.
정산서는 지출 원본이 아니라 스냅샷을 읽으므로, 정산을 취소한 뒤 지출이 바뀌어도 정산서는 바뀌지 않는다([정산 취소](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/settlement.md#정산-취소)).

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `settlement.settlement_method` | `settlement_method` | NULL | 정산 방식. `SINGLE_CURRENCY`(원화 통합)와 `BY_CURRENCY`(통화별). NULL이면 준비 중이라 아직 고르지 않음 |
| `settlement.settlement_currency` | `CHAR(3)` | NULL | 원화 통합의 정산 통화. NULL이면 통화별 정산이거나 아직 방식을 고르지 않음 |
| `settlement.created_at` | `TIMESTAMPTZ` | NULL | 정산 확정 시각. NULL이면 확정 전 |
| `settlement_expense.settlement_id` | `BIGINT` | NOT NULL, FK `settlement.id` | 포함 지출을 연결한 정산 |
| `settlement_expense.trip_id` | `BIGINT` | NOT NULL, FK `trip.id` | 정산의 여행 |
| `settlement_expense.expense_id` | `BIGINT` | NOT NULL, FK `expense.id` | 발행할 때 포함한 지출 |
| `settlement_expense.name` | `VARCHAR(50)` | NOT NULL | 확정할 때의 지출 이름 |
| `settlement_expense.paid_date` | `DATE` | NOT NULL | 확정할 때의 결제 날짜 |
| `settlement_expense.payment_method` | `payment_method` | NOT NULL | 확정할 때의 결제수단 |
| `settlement_expense.payer_trip_member_id` | `BIGINT` | NOT NULL, FK `trip_member.id` | 확정할 때의 결제자 |
| `settlement_expense.currency` | `CHAR(3)` | NOT NULL | 확정할 때의 결제 통화 |
| `settlement_expense.amount` | `BIGINT` | NOT NULL | 확정할 때의 최종 결제액. 결제 통화의 최소 단위 정수 |
| `settlement_expense.exchange_rate` | `DECIMAL(24,12)` | NOT NULL | 확정할 때의 적용 환율 |
| `settlement_expense.krw_amount` | `BIGINT` | NOT NULL | 확정할 때의 최종 결제액의 원화 환산액 |
| `settlement_expense_share.settlement_expense_id` | `BIGINT` | NOT NULL, FK `settlement_expense.id` | 부담액을 복사한 포함 지출 |
| `settlement_expense_share.trip_member_id` | `BIGINT` | NOT NULL, FK `trip_member.id` | 부담자 |
| `settlement_expense_share.amount` | `BIGINT` | NOT NULL | 확정할 때의 할인 반영 부담액. 결제 통화의 최소 단위 정수 |
| `settlement_expense_share.krw_amount` | `BIGINT` | NOT NULL | 확정할 때의 할인 반영 원화 부담액 |
| `settlement_total.settlement_id` | `BIGINT` | NOT NULL, FK `settlement.id` | 총액의 정산 |
| `settlement_total.currency` | `CHAR(3)` | NOT NULL | 정산 통화. 원화 통합이면 KRW, 통화별이면 결제 통화 |
| `settlement_total.amount` | `BIGINT` | NOT NULL | 확정할 때의 총액. 정산 통화의 최소 단위 정수 |
| `settlement_total.expense_count` | `INTEGER` | NOT NULL | 총액에 들어간 포함 지출 건수 |
| `settlement_balance.settlement_id` | `BIGINT` | NOT NULL, FK `settlement.id` | 결제액과 부담액의 정산 |
| `settlement_balance.trip_member_id` | `BIGINT` | NOT NULL, FK `trip_member.id` | 포함 지출의 결제자나 부담자 |
| `settlement_balance.currency` | `CHAR(3)` | NOT NULL | 정산 통화 |
| `settlement_balance.paid_amount` | `BIGINT` | NOT NULL | 확정할 때의 결제액 합계 |
| `settlement_balance.share_amount` | `BIGINT` | NOT NULL | 확정할 때의 부담액 합계 |
| `transfer.settlement_id` | `BIGINT` | NOT NULL, FK `settlement.id` | 송금 관계의 정산 |
| `transfer.trip_id` | `BIGINT` | NOT NULL, FK `trip.id` | 정산의 여행 |
| `transfer.sender_trip_member_id` | `BIGINT` | NOT NULL, FK `trip_member.id` | 송금인 |
| `transfer.receiver_trip_member_id` | `BIGINT` | NOT NULL, FK `trip_member.id` | 수령인 |
| `transfer.currency` | `CHAR(3)` | NOT NULL | 송금 통화 |
| `transfer.amount` | `BIGINT` | NOT NULL | 송금액 |
| `transfer.received_at` | `TIMESTAMPTZ` | NULL | 수령 확인 시각. NULL이면 확인하지 않음 |

- 서버는 발행 시각을 `settlement.created_at`에 기록한다.
- `settlement`에는 `issued_at`을 두지 않는다.
- 정산 Entity는 저장할 때 생성 시각을 기록하는 공통 `BaseEntity`를 상속하지 않고, 준비를 시작한 시각은 따로 보존하지 않는다. 이유: [ADR settlement-created-at-on-issue](../adr/2026-12-02-settlement-created-at-on-issue.md)
- `settlement_expense`는 `(settlement_id, expense_id)` 조합을 한 행만 두고, `expense_id` 단독 UNIQUE는 두지 않는다.
- `settlement_expense_share`는 `(settlement_expense_id, trip_member_id)` 조합을 한 행만 둔다.
- `settlement_expense_share`에는 배치가 탈퇴 회원의 부담액을 찾도록 `trip_member_id` 인덱스를 둔다.
- 서버는 스냅샷 컬럼을 확정할 때 한 번 저장하고, 지출을 수정하거나 삭제해도 스냅샷을 바꾸지 않는다.
- `settlement_total`은 `(settlement_id, currency)` 조합을, `settlement_balance`는 `(settlement_id, trip_member_id, currency)` 조합을 한 행만 둔다.
- `settlement_balance`에는 내 정산 조회가 참여자로 정산을 찾도록 `trip_member_id` 인덱스를 둔다.
- 서버는 잔액이 0인 결제자와 부담자도 `settlement_balance`에 저장한다. 보낼 금액과 받을 금액의 합계는 저장하지 않고 `paid_amount - share_amount`로 구한다. 이유: [ADR settlement-store-result-on-confirm](../adr/2026-12-23-settlement-store-result-on-confirm.md)
- 탈퇴 회원이 결제한 포함 지출은 서버가 `settlement_expense` 행과 그 행의 `settlement_expense_share` 행을 함께 삭제한다. 삭제 시점은 [유저 설계서](user.md#처리-흐름)를 따른다.
- 스냅샷에는 정산서에 보여 주지 않는 지출 품목, 수정 잠금과 생성 멱등 키를 복사하지 않는다.
- 스냅샷에는 참여자 닉네임을 복사하지 않는다. 정산서는 조회할 때의 여행방 닉네임을 보여 주고, 나간 회원과 탈퇴 회원은 조회할 때 계산한 표시 이름을 보여 준다.
- 여행 삭제, 나가기와 회원 탈퇴는 `trip_member` 행을 지우지 않는다.
- 행을 지우는 비로그인 참여자 삭제는 여행 확정 전에만 하므로, 정산이 참조하는 `trip_member` 행은 지워지지 않는다([여행과 참여자](trip.md#처리-흐름)).
- 서버는 금액 0원인 `transfer` 행을 저장하지 않는다.
- 서버는 송금인과 수령인을 `trip_member.id`로 저장한다. 비로그인 참여자도 송금인이 될 수 있다.

### 처리 흐름

다음 식은 참여자의 잔액이다.

```text
# 참여자 잔액
참여자 잔액 = 참여자가 결제한 금액 합계 - 참여자의 부담액 합계
양수: 받을 금액
음수: 보낼 금액
0: 송금 관계를 만들지 않음
```

다음은 미리보기의 호출 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: POST /api/v1/trips/{tripId}/settlements/{settlementId}/previews
    Server->>DB: BEGIN
    Server->>Server: 관리자 권한 검증
    Server->>DB: 정산 행 SELECT FOR NO KEY UPDATE
    Server->>Server: 상태, 준비 소유권, 토큰과 만료 검증
    Server->>DB: 점유한 지출과 부담액 조회
    Server->>Server: 잔액과 송금 관계 계산
    Server->>DB: 정산 방식과 정산 통화 저장
    Server->>DB: COMMIT
    Server-->>App: 200 미리보기 결과
```

다음은 정산 확정의 호출 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: POST /api/v1/trips/{tripId}/settlements/{settlementId}/confirm
    Server->>DB: BEGIN
    Server->>Server: 관리자 권한 검증
    Server->>DB: 정산 행 SELECT FOR NO KEY UPDATE
    Server->>Server: 상태, 준비 소유권, 토큰, 만료와 정산 방식 일치 검증
    Server->>DB: 점유한 지출과 부담액 조회
    Server->>Server: 잔액과 송금 관계 다시 계산
    Server->>DB: 포함 지출 스냅샷과 부담액 스냅샷 저장
    Server->>DB: settlement_total, settlement_balance 저장
    Server->>DB: transfer 저장
    Server->>DB: IN_PROGRESS 또는 COMPLETED 전환과 created_at 기록
    Server->>DB: COMMIT
    Server-->>App: 200 정산서 결과
```

- 원화 통합이면 서버는 각 지출의 원화 결제액과 원화 부담액으로 잔액을 계산한다.
- 통화별이면 서버는 결제 통화별로 잔액을 계산하고, 서로 다른 통화를 직접 상계하지 않는다.
- 서버는 잔액이 0이 아닌 참여자를 `trip_member.id` 오름차순으로 정렬한다.
- 서버는 비트마스크 DP(Dynamic Programming)로 잔액 합이 0인 겹치지 않는 그룹을 가장 많이 만든다.
- 그룹 수가 같은 나누기가 여럿이면 서버는 각 그룹과 그룹 순서를 `trip_member.id` 오름차순으로 정렬해 숫자 사전순으로 앞서는 나누기를 고른다.
- 송금 횟수는 잔액이 0이 아닌 참여자 수에서 그룹 수를 뺀 값이다.
- 서버는 그룹마다 송금인은 보낼 금액이 큰 순, 수령인은 받을 금액이 큰 순으로 한 번 정렬한다.
- 보낼 금액이나 받을 금액이 같으면 서버는 `trip_member.id`가 작은 참여자를 앞에 둔다.
- 서버는 앞에서부터 둘의 남은 금액 중 작은 금액을 보내고, 남은 금액이 0이 된 사람만 다음 사람으로 넘긴다.
- 서버는 남은 금액으로 다시 정렬하지 않는다.
- 같은 입력이면 서버는 같은 송금 결과를 계산한다.
- 서버는 미리보기할 때 정산 방식과 정산 통화만 저장하고 계산 결과는 저장하지 않는다. 점유한 지출은 수정하거나 삭제할 수 없어 확정할 때 다시 계산해도 결과가 같다.
- 다른 방식으로 다시 미리보기를 요청하면 서버는 저장한 정산 방식과 정산 통화를 새 방식에 맞게 바꾼다.
- 서버는 미리보기와 확정에 같은 지출 입력, 저장된 금액과 정렬 기준을 적용한다.
- 서버는 계산에 쓴 지출 조회 결과로 미리보기의 참여자별 지출 내역을 만든다. 지출은 결제 날짜 오름차순, 같으면 지출 ID 오름차순으로 담는다.
- 확정할 때 서버는 요청한 정산 방식이 저장한 방식과 같은지 검증한다.
- 저장할 송금 관계가 0건이면 서버는 `IN_PROGRESS`를 거치지 않고 `COMPLETED`로 전환한다. 이유: [ADR settlement-zero-transfer-completes](../adr/2026-11-27-settlement-zero-transfer-completes.md)
- 확정하면 서버는 준비 만료 시각을 비운다.
- 확정해도 서버는 지출의 `settlement_id`를 유지한다.
- 서버는 잔액 계산에 쓴 지출과 같은 지출을 스냅샷으로 저장한다. 정산 행을 잠근 동안 점유한 지출은 수정하거나 삭제할 수 없어, 계산과 저장 사이에 지출 값이 바뀌지 않는다.
- 서버는 지출의 `expense_share_amount` 행마다 `settlement_expense_share` 행을 저장한다.
- 서버는 정산 통화마다 `settlement_total` 행을, 결제자나 부담자인 참여자의 정산 통화마다 `settlement_balance` 행을 저장한다.

민지가 숙소비 90,000원을, 지훈이 식사비 30,000원을 내고 두 지출을 민지, 지훈, 서연이 균등하게 부담한다고 가정한다.
다음은 송금 관계와 발행 시각의 가상 예시다.

```text
1. 14:00에 관리자가 두 지출로 정산 900을 준비한다.
   결과: `status = DRAFT`, `created_at`은 NULL이다. 두 지출에 `settlement_id = 900`을 기록한다.

2. 14:02에 미리보기를 확인한다.
   결과: 잔액은 민지 +50,000원, 지훈 -10,000원, 서연 -40,000원이다. 송금 관계는 서연이 민지에게 40,000원, 지훈이 민지에게 10,000원이다.

3. 14:03에 정산을 확정한다.
   결과: `status = IN_PROGRESS`, `created_at`은 14:03이다. 두 지출의 스냅샷, 부담액 스냅샷 여섯 건, 총액 120,000원, 참여자 세 명의 결제액과 부담액, 송금 관계 두 건을 저장하고 지출 점유를 유지한다.
```

### 쿼리

서버는 아래 두 쿼리를 확정 트랜잭션에서 정산 행을 잠근 뒤 실행한다.
다음 쿼리는 정산이 점유한 지출을 포함 지출 스냅샷으로 저장한다.

```sql
-- 포함 지출 스냅샷 저장
INSERT INTO settlement_expense (
    settlement_id, trip_id, expense_id,
    name, paid_date, payment_method, payer_trip_member_id,
    currency, amount, exchange_rate, krw_amount,
    created_at, updated_at
)
SELECT :settlement_id, e.trip_id, e.id,
       e.name, e.paid_date, e.payment_method, e.payer_trip_member_id,
       e.currency, e.amount, e.exchange_rate, e.krw_amount,
       :now, :now
FROM expense e
WHERE e.settlement_id = :settlement_id
  AND e.trip_id = :trip_id
  AND e.deleted_at IS NULL;
```

다음 쿼리는 포함 지출 스냅샷마다 지출의 부담액을 복사한다.

```sql
-- 부담액 스냅샷 저장
INSERT INTO settlement_expense_share (settlement_expense_id, trip_member_id, amount, krw_amount)
SELECT se.id, sa.trip_member_id, sa.amount, sa.krw_amount
FROM settlement_expense se
JOIN expense_share_amount sa ON sa.expense_id = se.expense_id
WHERE se.settlement_id = :settlement_id;
```

### 트랜잭션과 동시성

- 서버는 미리보기 트랜잭션에서 요청자 권한을 확인한 뒤 정산 행을 잠근다.
- 행을 잠근 뒤 서버는 `deleted_at IS NULL`, `DRAFT`, 준비 소유권, 토큰과 만료를 검증한다.
- 검증을 통과하면 서버는 정산 방식과 정산 통화를 저장하고 커밋한 뒤 미리보기 결과를 반환한다.
- 서버는 확정 트랜잭션에서 요청자 권한을 확인한 뒤 정산 행을 잠근다.
- 행을 잠근 뒤 서버는 `deleted_at IS NULL`, `DRAFT`, 준비 소유권, 토큰, 만료와 정산 방식 일치를 확인한다.
- 확인을 통과하면 서버는 정산 행을 잠근 시점에 이 정산이 점유한 지출로 다시 계산한다.
- 서버는 포함 지출 스냅샷, 부담액 스냅샷, 송금 관계 저장과 상태 전환을 한 트랜잭션에서 실행한다.
- 서버는 커밋한 뒤 저장한 결과로 정산서를 제공한다.

### 실패 처리

- 미리보기를 하지 않았거나 요청한 정산 방식이 저장한 방식과 다르면 서버는 확정을 거절한다.
- 포함 지출 스냅샷의 저장 행 수가 잔액 계산에 쓴 지출 수와 다르면 서버는 확정 트랜잭션을 롤백한다.
- 확정 중 저장이 하나라도 실패하면 서버는 확정 트랜잭션 전체를 롤백한다.

### 검증

- 같은 입력으로 미리보기와 확정을 하면 서버는 같은 송금 관계를 저장한다.
- 지출과 참여자의 입력 순서가 달라도 서버는 같은 송금 관계를 계산한다.
- 서버가 계산한 송금 횟수는 가능한 가장 적은 횟수다.
- 확정 중 송금 관계 저장이 실패하면 서버는 포함 지출 스냅샷, 부담액 스냅샷과 상태 전환도 롤백한다.
- 정산을 확정하면 서버는 포함 지출 수만큼 포함 지출 스냅샷을, 그 지출의 부담액 행 수만큼 부담액 스냅샷을 저장한다.
- 확정한 정산의 지출 스냅샷은 확정할 때의 지출 이름, 결제 날짜, 결제수단, 결제자, 통화, 결제액, 환율과 원화 환산액과 같다.
- 같은 정산의 확정을 두 번 요청하면 서버는 송금 관계를 한 번만 저장한다.
- 정산을 확정하면 서버는 `created_at`에 확정 시각을 기록한다.
- 송금 관계가 0건인 정산을 확정하면 서버는 `COMPLETED`로 전환하고 `created_at`에 확정 시각을 기록한다.

## 수령 확인과 취소

서버는 수령 확인과 취소, 발행, 만료 정리가 같은 정산을 동시에 바꾸지 않도록 정산 행을 잠근 뒤 상태를 다시 검증한다.

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `settlement.canceled_at` | `TIMESTAMPTZ` | NULL | 발행 정산을 취소한 시각. NULL이면 취소하지 않은 정산 |

- 서버는 취소 시각을 `settlement.updated_at`으로 대신하지 않는다. `updated_at`은 행을 바꿀 때마다 갱신하므로 취소 시각을 보존하지 못한다.
- `status = CANCELED`인 정산만 `canceled_at`에 값이 있다.

### 처리 흐름

다음 표는 요청별 검증과 같은 트랜잭션의 변경이다.

| 요청 | 검증 | 같은 트랜잭션의 변경 |
| --- | --- | --- |
| [수령 확인(`confirmTransferReceipt`)](../../src/main/resources/api-docs/domains/settlement.yml) | `IN_PROGRESS`, 로그인한 실제 수령인, 확인하지 않은 송금 | `received_at` 기록, 확인할 수 있는 나머지 관계가 모두 끝나면 `COMPLETED` 전환 |
| [정산 취소(`cancelSettlement`)](../../src/main/resources/api-docs/domains/settlement.yml) | 관리자, `IN_PROGRESS`, 수령 확인 0건 | `CANCELED` 전환과 `canceled_at` 기록, 정산을 가리키는 지출의 `settlement_id` 해제 |

다음은 발행 정산 취소의 호출 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: POST /api/v1/trips/{tripId}/settlements/{settlementId}/cancel
    Server->>DB: BEGIN
    Server->>Server: 관리자 권한 검증
    Server->>DB: 정산 행 SELECT FOR NO KEY UPDATE
    Server->>DB: 수령 확인 여부 조회
    alt IN_PROGRESS이며 수령 확인 0건
        Server->>DB: 지출 settlement_id 해제
        Server->>DB: CANCELED 전환과 canceled_at 기록
        Server->>DB: COMMIT
        Server-->>App: 200 취소 결과
    else 취소할 수 없음
        Server->>DB: ROLLBACK
        Server-->>App: 409 SETTLEMENT_CANCELLATION_NOT_ALLOWED
    end
```

- 첫 수령 확인을 기록해도 서버는 별도 상태를 추가하지 않고 `IN_PROGRESS`를 유지한다.
- 수령 확인이 한 건이라도 있으면 서버는 정산 취소를 거절한다.
- 송금 관계가 0건이라 확정할 때 `COMPLETED`가 된 정산은 `IN_PROGRESS`를 거치지 않으므로 서버는 취소를 거절한다([정산 취소](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/settlement.md#정산-취소)).
- 수령인이 탈퇴했거나 여행을 나간 송금 관계는 서버가 확인할 수 없는 관계로 보고 완료 판단에서 제외한다.
- 송금인만 탈퇴했으면 로그인한 수령인은 수령을 확인할 수 있다.
- 완료하거나 취소한 정산에서 탈퇴 회원의 송금 관계와 금액을 삭제하는 시점은 [유저 설계서](user.md#처리-흐름)를 따른다.
- 정산을 취소해도 서버는 `settlement_expense`, `settlement_expense_share`, `settlement_total`, `settlement_balance`와 `transfer` 행을 지우거나 바꾸지 않는다. 취소된 정산서는 이 행으로 만든다.
- 취소한 정산의 지출을 다시 정산하면 서버는 새 정산 ID로 준비한다.

앞의 정산 900에 지훈이 민지에게 보내는 10,000원과 서연이 민지에게 보내는 40,000원이 있다고 가정한다.
다음은 수령 확인과 취소의 가상 예시다.

```text
1. 민지가 지훈의 10,000원을 받았다고 확인한다.
   결과: 정산 상태는 `IN_PROGRESS`로 남는다. 이후 관리자의 정산 취소는 거절한다.

2. 민지가 서연의 40,000원도 받았다고 확인한다.
   결과: 정산 상태는 `COMPLETED`로 바뀐다.

3. 1번 대신 수령 확인 전에 관리자가 정산 900을 취소한다.
   결과: 정산 상태는 `CANCELED`로 바뀌고 숙소비 지출 101의 `settlement_id`는 NULL이 된다. 정산 900의 스냅샷과 송금 관계는 남는다.

4. 지출 101의 결제액을 120,000원으로 수정한 뒤 정산 901로 다시 확정한다.
   결과: 서버는 `settlement_expense`에 (901, 101)을 120,000원으로 저장한다. (900, 101)의 90,000원은 바뀌지 않으며, `expense_id` 단독 UNIQUE가 없으므로 두 행을 함께 저장한다.
```

### 쿼리

서버는 관리자 권한을 확인한 뒤 취소 트랜잭션에서 아래 쿼리를 차례로 실행한다.
다음 쿼리는 취소할 정산 행을 잠근다.

```sql
-- 취소할 정산 행 잠금
SELECT id, status
FROM settlement
WHERE id = :settlement_id
  AND trip_id = :trip_id
  AND deleted_at IS NULL
FOR NO KEY UPDATE;
```

다음 쿼리는 정산에 수령 확인한 송금 관계가 있는지 확인한다.

```sql
-- 수령 확인 여부
SELECT EXISTS (
    SELECT 1
    FROM transfer
    WHERE settlement_id = :settlement_id
      AND received_at IS NOT NULL
);
```

다음 쿼리는 정산이 점유한 지출의 점유를 푼다.

```sql
-- 취소한 정산의 지출 점유 해제
UPDATE expense
SET settlement_id = NULL
WHERE id IN (
      SELECT id
      FROM expense
      WHERE settlement_id = :settlement_id
        AND trip_id = :trip_id
      ORDER BY id
      FOR UPDATE
  )
  AND settlement_id = :settlement_id
  AND trip_id = :trip_id;
```

하위 쿼리는 [선택한 지출 일괄 점유](#쿼리)와 같이 지출 ID 오름차순으로 행 잠금을 얻는다.

다음 쿼리는 정산을 `CANCELED`로 바꾸고 취소 시각을 기록한다.

```sql
-- 발행 정산 취소
UPDATE settlement
SET status = 'CANCELED',
    canceled_at = :now,
    updated_at = :now
WHERE id = :settlement_id
  AND trip_id = :trip_id
  AND deleted_at IS NULL
  AND status = 'IN_PROGRESS'
RETURNING id;
```

### 트랜잭션과 동시성

- 서버는 수령 확인과 정산 취소를 같은 정산 행의 잠금을 얻은 트랜잭션에서 실행한다.
- 서버는 정산 행을 잠근 뒤 정산 상태와 수령 확인 건수를 다시 확인한다.
- 서버는 지출 점유 해제와 `CANCELED` 전환을 한 트랜잭션에서 실행한다.
- 정산 취소는 정산 행을 잠근 뒤 지출 행을 잠근다. 수령 확인은 정산 행을 잠근 뒤 송금 관계 행을 갱신한다.
- 지출 수정 잠금 획득과 정산 준비는 `settlement_id`가 NULL인 지출만 바꾸므로, 취소가 커밋되기 전에는 취소 중인 정산의 지출을 바꾸지 않는다.

### 실패 처리

- 요청자가 여행 관리자가 아니면 서버는 `403`으로 거절한다.
- 정산 행이 없거나 경로의 여행에 속하지 않으면 서버는 `404`로 응답한다.
- 정산 행을 잠근 뒤 상태가 `IN_PROGRESS`가 아니면 서버는 `409 SETTLEMENT_CANCELLATION_NOT_ALLOWED`로 거절한다.
- 수령 확인한 송금 관계가 있으면 서버는 `409 SETTLEMENT_CANCELLATION_NOT_ALLOWED`로 거절한다.
- `CANCELED` 전환의 갱신이 0건이면 서버는 지출 점유 해제까지 롤백한다.

### 검증

- 같은 정산에 수령 확인과 취소를 동시에 요청하면 서버는 둘 중 하나만 반영한다.
- 수령 확인이 0건인 `IN_PROGRESS` 정산을 관리자가 취소하면 서버는 `CANCELED`로 바꾸고 포함 지출의 `settlement_id`를 NULL로 바꾼다.
- 정산을 취소하면 서버는 `canceled_at`에 취소 시각을 기록한다.
- 송금 관계가 0건인 `COMPLETED` 정산을 취소하면 서버는 `409`로 거절한다.
- 이미 `CANCELED`인 정산을 다시 취소하면 서버는 `409`로 거절한다.
- 정산을 취소하면 서버는 그 정산의 포함 지출 스냅샷, 부담액 스냅샷과 송금 관계를 그대로 둔다.
- 취소한 정산의 지출을 다시 정산하면 서버는 새 정산 ID로 포함 지출 스냅샷을 저장한다.

## 정산서 조회

서버는 개인 정산서를 저장하지 않고, 조회할 때마다 저장한 총액과 참여자별 금액, 포함 지출 스냅샷, 부담액 스냅샷과 송금 관계로 만든다([유저 설계서](user.md#처리-흐름)).
이 절은 [정산서 조회 API](../../src/main/resources/api-docs/domains/settlement.yml)(`listTripSettlements`, `getSettlement`, `getSettlementStatement`, `listMySettlementStatements`, `getMySettlementStatement`)를 다룬다.
조회 조건과 표시 기준은 [정산서 조회와 공유](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/settlement.md#정산서-조회와-공유)를 따른다.

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `settlement.records_deleted_at` | `TIMESTAMPTZ` | NULL | 탈퇴 회원의 정산서 스냅샷이나 송금 관계를 처음 삭제한 시각. NULL이면 삭제한 기록이 없는 정산 |

- 서버는 정산에서 탈퇴 회원의 기록을 처음 삭제할 때 `records_deleted_at`을 기록하고, 다시 삭제해도 값을 바꾸지 않는다.
- 서버는 `records_deleted_at`을 NULL로 되돌리지 않는다.

### 처리 흐름

다음은 정산 목록과 정산서를 조회하는 호출 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: 정산 목록 또는 정산서 조회 요청
    Server->>DB: BEGIN READ ONLY, REPEATABLE READ
    Server->>DB: 조회 권한과 발행 정산 확인
    alt 조회할 수 있음
        Server->>DB: 정산 결과, 지출 스냅샷, 부담액 스냅샷, 송금 관계와 참여자 조회
        Server->>Server: 저장한 금액으로 잔액과 내 송금 총액 계산
        Server->>DB: COMMIT
        Server-->>App: 200 조회 결과
    else 조회할 수 없음
        Server->>DB: ROLLBACK
        Server-->>App: 오류 응답
    end
```

다음 표는 조회 경로별 권한과 대상이다.

| 경로 | 권한 | 대상 |
| --- | --- | --- |
| 여행 정산 목록과 상세 | 여행에 접근하는 참여 중 회원 | 그 여행의 발행 정산 |
| 참여자별 정산서 | 여행에 접근하는 참여 중 회원 | 포함 지출의 결제자나 부담자 중 탈퇴하지 않은 참여자 |
| 내 정산 목록과 상세 | 로그인한 회원 본인 | 본인이 포함 지출의 결제자나 부담자인 발행 정산 |

- 발행 정산은 `deleted_at`이 NULL이고 `status`가 `DRAFT`가 아닌 정산이다.
- 서버는 상태 필터를 `settlement.status`에 적용한다.
- 내 정산 조회에서 서버는 `trip_member.status`, 여행 접근 가능 여부와 여행 삭제 여부를 조건으로 쓰지 않는다. 나간 회원, 접근이 차단된 여행의 참여자와 삭제된 여행의 참여자도 본인 정산서를 조회해야 하기 때문이다.
- 여행 삭제는 지출과 진행 중이거나 완료한 정산이 없을 때만 하므로, 관리자가 여행을 삭제한 뒤 남는 발행 정산은 `CANCELED`뿐이다([여행 삭제](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/trip.md#여행-삭제)). 서버는 여행을 삭제해도 그 정산의 스냅샷과 송금 관계를 지우지 않는다.
- 관리자가 탈퇴해 삭제한 여행에는 `IN_PROGRESS`와 `COMPLETED` 정산도 남는다([관리자 탈퇴](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/user.md#관리자-탈퇴)).
- 서버는 잔액이 0이고 송금 관계가 없는 결제자와 부담자의 정산도 내 정산에 포함한다.
- 내 정산 목록과 상세, 탈퇴 영향 조회에서 서버는 요청자가 나갔거나 삭제된 여행의 이름을 [나간 여행방과 삭제된 여행방 이름](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/settlement.md#나간-여행방과-삭제된-여행방-이름)에 따라 바꿔 내린다. 번호는 필터를 적용하기 전에 요청자가 참여한 여행 전체와 여행별 첫 발행 시각(본인이 포함된 발행 정산의 `MIN(settlement.created_at)`)으로 조회할 때마다 계산하며, 시각이 같으면 여행 ID 순이다.

다음 표는 응답 값을 만드는 기준이다.

| 값 | 기준 |
| --- | --- |
| 포함 지출 건수 | 정산의 `settlement_total.expense_count` 합계 |
| 총액 | `settlement_total.amount`. 원화 통합이면 KRW 한 행, 통화별이면 결제 통화마다 한 행 |
| 정산서의 통화별 지출 건수 | 총액과 같은 `settlement_total` 행의 `expense_count` |
| 결제액과 부담액 | 참여자의 `settlement_balance.paid_amount`와 `share_amount` |
| 송금 관계 | 저장한 `transfer` 행 |
| 내 송금 총액 | 요청자의 `settlement_balance`에서 부담액이 결제액보다 큰 통화의 차액 |
| 수령 확인 가능 여부 | 정산이 `CANCELED`가 아니고 수령인의 `trip_member.status`가 `MEMBER`이면 가능 |
| 정산 참여자 | `settlement_balance` 행이 있는 참여자 |

- 서버는 조회할 때 총액과 잔액을 스냅샷으로 다시 계산하지 않는다. 탈퇴 회원의 스냅샷이나 송금 관계를 삭제해도 총액과 남은 참여자의 금액은 확정할 때와 같다.
- 원화 통합의 결제액과 부담액은 확정할 때 원화 환산액(`krw_amount`)을, 통화별 정산은 결제 통화 금액(`amount`)을 합산한 값이다.
- 서버는 미리보기와 확정에 같은 잔액 계산 기준을 적용한다.
- 서버는 송금 관계를 다시 계산하지 않는다.
- 서버는 송금 관계를 통화 순서(`KRW`, `JPY`, `USD`, `EUR`, `CNY`)와 `transfer.id` 오름차순으로 반환한다. 확정할 때 계산한 순서대로 저장하므로 같은 통화 안의 ID 순서가 계산 순서다.
- 통화 코드를 문자열로 정렬하면 이 순서가 되지 않으므로, 서버는 통화 순서를 정해 정렬한다.
- 서버는 잔액을 같은 통화 순서로 반환한다.
- 내 송금 총액에는 수령 확인이 끝난 송금도 넣는다.
- 요청자가 보낼 송금이 없으면 서버는 내 송금 총액을 빈 목록으로 반환한다.
- `settlement.records_deleted_at`에 값이 있는 정산도 서버는 확정할 때와 같은 내 송금 총액을 반환한다([공동 기록과 미완료 정산](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/user.md#공동-기록과-미완료-정산)).
- 송금인과 수령인의 `trip_member.status`가 모두 `WITHDRAWN`이면 서버는 그 송금 관계를 응답에서 뺀다.
- 서버는 정산서 참여자, 그 참여자의 송금 상대와 포함 지출의 결제자를 정산서의 참여자 목록에 담는다.
- 탈퇴한 참여자의 표시 이름은 여행 상세와 같은 기준으로 만든다([SettlementParticipant](../../src/main/resources/api-docs/domains/settlement.yml)).
- 나간 회원의 표시 이름은 여행 상세와 같은 `나간 회원 N`으로 만든다([여행과 참여자](trip.md#처리-흐름)).

### 쿼리

서버는 여행 접근 권한을 확인한 뒤 조회 트랜잭션에서 다음 쿼리로 여행의 발행 정산을 찾는다.
`:status`가 NULL이면 상태 필터를 적용하지 않는다.
`:offset`은 요청의 `page`에 `size`를 곱한 값이다.

```sql
-- 여행의 발행 정산
SELECT id, trip_id, status, settlement_method, created_at
FROM settlement
WHERE trip_id = :trip_id
  AND deleted_at IS NULL
  AND status <> 'DRAFT'
  AND (:status IS NULL OR status = :status)
ORDER BY created_at DESC, id DESC
LIMIT :size OFFSET :offset;
```

다음 쿼리는 요청자가 결제자나 부담자인 발행 정산을 찾으며, `:member_id`로 본인 확인을 함께 한다.
`:trip_id`가 NULL이면 여행 필터를 적용하지 않는다.
상세 조회는 같은 조건에 정산 ID를 더하고 정렬과 페이지를 적용하지 않는다.

```sql
-- 내 발행 정산
SELECT s.id, s.trip_id, s.status, s.settlement_method, s.created_at,
       t.name, t.start_date, t.end_date,
       tm.id AS trip_member_id
FROM trip_member tm
JOIN trip t ON t.id = tm.trip_id
JOIN settlement s ON s.trip_id = tm.trip_id
WHERE tm.member_id = :member_id
  AND (:trip_id IS NULL OR tm.trip_id = :trip_id)
  AND s.deleted_at IS NULL
  AND s.status <> 'DRAFT'
  AND (:status IS NULL OR s.status = :status)
  AND EXISTS (
      SELECT 1
      FROM settlement_balance sb
      WHERE sb.settlement_id = s.id
        AND sb.trip_member_id = tm.id
  )
ORDER BY s.created_at DESC, s.id DESC
LIMIT :size OFFSET :offset;
```

구현에서는 우선 두 목록을 발행 뒤 바뀌지 않는 `created_at`으로 정렬해, 상태가 바뀌어도 항목의 순서를 유지한다.
결제 상세도 우선 결제 날짜와 지출 ID 순서로 정렬한다.
서버는 같은 조건의 건수를 조회 트랜잭션에서 세어 `page.totalElements`를 만든다.

다음 쿼리는 목록에 담을 정산들의 지출 건수, 총액과 참여자별 금액을 구한다.
서버는 참여자별 금액에서 요청자의 행만 골라 내 송금 총액을 만든다.

```sql
-- 정산별 지출 건수와 총액
SELECT settlement_id, currency, amount, expense_count
FROM settlement_total
WHERE settlement_id IN (:settlement_ids);

-- 정산별 참여자의 결제액과 부담액
SELECT settlement_id, trip_member_id, currency, paid_amount, share_amount
FROM settlement_balance
WHERE settlement_id IN (:settlement_ids);
```

다음 쿼리는 권한을 확인한 정산서의 결제 상세를 구한다.

```sql
-- 정산서의 결제 상세
SELECT se.expense_id, se.name, se.paid_date, se.payment_method, se.currency, se.exchange_rate,
       se.amount, se.krw_amount, se.payer_trip_member_id,
       COALESCE(ss.amount, 0) AS share_amount,
       COALESCE(ss.krw_amount, 0) AS krw_share_amount
FROM settlement_expense se
LEFT JOIN settlement_expense_share ss
       ON ss.settlement_expense_id = se.id
      AND ss.trip_member_id = :trip_member_id
WHERE se.settlement_id = :settlement_id
ORDER BY se.paid_date, se.expense_id;
```

### 트랜잭션과 동시성

- 서버는 한 조회의 쿼리를 `REPEATABLE READ` 읽기 전용 트랜잭션에서 실행한다. 조회 중에 정산 취소나 수령 확인이 커밋되어도 한 시점의 값으로 응답하기 위해서다.
- 서버는 조회에서 정산과 지출의 행 잠금을 얻지 않는다.
- 서버는 조회로 정산 상태와 수령 확인 시각을 바꾸지 않는다.

### 실패 처리

- 여행에 접근할 수 없는 회원이 여행 경로를 조회하면 서버는 `403`으로 거절한다.
- 요청한 정산이 경로의 여행에 속한 발행 정산이 아니면 서버는 `404`로 응답한다.
- 요청한 참여자가 포함 지출의 결제자나 부담자가 아니면 서버는 `404`로 응답한다.
- 요청한 참여자가 탈퇴했으면 서버는 `404`로 응답한다([공동 기록과 미완료 정산](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/user.md#공동-기록과-미완료-정산)).
- 본인이 포함되지 않은 정산을 내 정산 상세로 요청하면 서버는 `404`로 응답한다.

### 검증

- 여행 관리자가 내 정산 목록을 조회하면 서버는 관리자가 결제자나 부담자인 정산만 반환한다.
- 잔액이 0인 부담자가 내 정산 목록을 조회하면 서버는 그 정산을 반환한다.
- 나간 회원이 내 정산 목록을 조회하면 서버는 나가기 전과 후에 발행한 본인 포함 정산을 반환한다.
- 상태 필터 없이 목록을 조회하면 서버는 `DRAFT` 정산을 반환하지 않는다.
- 여행 ID로 내 정산 목록을 조회하면 서버는 그 여행의 본인 포함 정산만 반환한다.
- 참여한 적 없는 여행의 ID로 내 정산 목록을 조회하면 서버는 `200`과 빈 목록으로 응답한다.
- 요청자의 송금을 모두 수령 확인한 `IN_PROGRESS` 정산을 `COMPLETED` 필터로 조회하면 서버는 그 정산을 반환하지 않는다.
- 요청자의 송금 일부를 수령 확인해도 서버는 같은 내 송금 총액을 반환한다.
- 확정한 정산의 정산서를 조회하면 서버는 확정 때의 미리보기와 같은 잔액을 반환한다.
- 비로그인 참여자의 정산서를 조회하면 서버는 그 참여자의 잔액, 송금 관계와 결제 상세를 반환한다.
- 탈퇴한 결제자나 부담자의 정산서를 조회하면 서버는 `404`로 응답한다.
- 목록을 조회하면 서버는 발행 시각이 늦은 정산부터 반환하고, 발행 시각이 같으면 정산 ID가 큰 정산부터 반환한다.
- 결제 상세를 조회하면 서버는 지출을 결제 날짜 오름차순과 적용 환율로 반환하고, 결제 날짜가 같으면 지출 ID 오름차순으로 반환한다.
- 수령인이 나갔거나 탈퇴한 송금 관계를 조회하면 서버는 수령 확인 불가로 반환하고 기존 수령 확인 시각을 유지한다.
- 송금인과 수령인이 모두 탈퇴한 송금 관계가 있으면 서버는 그 관계를 응답에서 뺀다.
- 탈퇴 회원의 기록을 삭제한 정산을 조회하면 서버는 확정할 때와 같은 총액, 지출 건수, 잔액과 내 송금 총액을 반환한다.
- 취소한 정산의 지출을 수정하거나 삭제한 뒤 취소된 정산서를 조회하면 서버는 확정할 때의 지출 값과 잔액을 반환한다.
- 취소된 정산서를 조회하면 서버는 모든 송금 관계의 수령 확인 가능 여부를 false로 반환한다.
- 취소된 정산만 있는 여행을 삭제한 뒤 내 정산 목록을 조회하면 서버는 그 취소된 정산을 반환한다.
