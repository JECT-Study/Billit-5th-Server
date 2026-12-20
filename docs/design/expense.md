# 지출 설계서

## 개요

이 설계서는 지출의 계산과 저장, 지출 생성 멱등성, 지출 수정 잠금, 지출 삭제, 영수증 이미지 처리와 지출 임시저장본을 다룬다.
정산 준비가 지출을 점유하는 처리와 두 잠금의 경합은 [정산 설계서](settlement.md#정산-준비-잠금)를, 기본 환율 조회는 [환율 설계서](exchange-rate.md)를 따른다.
업무 규칙은 [지출 정책서](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/expense.md)와 [환율 정책서](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/exchange-rate.md)를 따른다.

## 지출 저장

서버는 지출, 품목, 품목별 부담자와 최종 부담액을 한 트랜잭션으로 저장하고, 적용 환율을 지출에 값으로 복사한다.

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `expense.trip_id` | `BIGINT` | NOT NULL, FK `trip.id` | 지출이 속한 여행 |
| `expense.name` | `VARCHAR(50)` | NOT NULL | 지출명 |
| `expense.split_type` | `split_type` | NOT NULL | 분배 방식. `EQUAL`(전체 1/N)과 `ITEM`(품목별 분배) |
| `expense.original_amount` | `BIGINT` | NOT NULL | 할인 전 총액 |
| `expense.discount_amount` | `BIGINT` | NOT NULL | 전체 할인액 |
| `expense.amount` | `BIGINT` | NOT NULL | 최종 결제액 |
| `expense.currency` | `CHAR(3)` | NOT NULL | 결제 통화 |
| `expense.paid_date` | `DATE` | NOT NULL | 회원이 입력한 결제 당시의 현지 날짜 |
| `expense.payment_method` | `payment_method` | NOT NULL | 결제 수단. `CARD`, `CASH`, `TRAVEL_CARD` 중 하나 |
| `expense.payer_trip_member_id` | `BIGINT` | NOT NULL, FK `trip_member.id` | 결제자 |
| `expense.created_by_trip_member_id` | `BIGINT` | NOT NULL, FK `trip_member.id` | 기록자 |
| `expense.exchange_rate` | `DECIMAL(24,12)` | NOT NULL | 적용 환율. 결제 통화 1단위의 원화 금액 |
| `expense.exchange_rate_source` | `rate_source` | NOT NULL | 환율 결정 방식. `AUTO`(API 환율)와 `MANUAL`(직접 입력) |
| `expense.exchange_rate_provider` | `VARCHAR(50)` | NULL | 자동 환율을 고시한 기관의 코드. `ECB`는 유럽중앙은행. NULL이면 직접 입력 환율 또는 원화 지출 |
| `expense.exchange_rate_base_date` | `DATE` | NULL | 자동 환율의 실제 기준일. 결제일과 다를 수 있음. NULL이면 직접 입력 환율 또는 원화 지출 |
| `expense.krw_amount` | `BIGINT` | NOT NULL | 최종 결제액의 원화 환산액. 1원 단위 |
| `expense.settlement_id` | `BIGINT` | NULL, FK `settlement.id` | 지출을 점유한 정산. NULL이면 점유한 정산이 없음 |
| `expense.deleted_at` | `TIMESTAMPTZ` | NULL | 삭제 시각. NULL이면 삭제하지 않은 지출 |
| `expense_item.expense_id` | `BIGINT` | NOT NULL, FK `expense.id` | 품목이 속한 지출 |
| `expense_item.name` | `VARCHAR(50)` | NULL | 품목명. NULL이면 입력하지 않음 |
| `expense_item.original_name` | `VARCHAR(100)` | NULL | 영수증의 품목 원문 이름. NULL이면 입력하지 않음 |
| `expense_item.amount` | `BIGINT` | NOT NULL | 할인 전 품목 금액 |
| `expense_item.discount_amount` | `BIGINT` | NOT NULL | 상품 할인액 |
| `expense_item.sort_order` | `INTEGER` | NOT NULL | 화면 표시 순서 |
| `expense_item_member.expense_item_id` | `BIGINT` | NOT NULL, FK `expense_item.id` | 부담자가 나누는 품목 |
| `expense_item_member.expense_id` | `BIGINT` | NOT NULL, FK `expense.id` | 품목이 속한 지출 |
| `expense_item_member.trip_member_id` | `BIGINT` | NOT NULL, FK `trip_member.id` | 품목의 부담자 |
| `expense_share_amount.expense_id` | `BIGINT` | NOT NULL, FK `expense.id` | 부담액의 지출 |
| `expense_share_amount.trip_id` | `BIGINT` | NOT NULL, FK `trip.id` | 부담액의 여행 |
| `expense_share_amount.trip_member_id` | `BIGINT` | NOT NULL, FK `trip_member.id` | 부담자 |
| `expense_share_amount.amount` | `BIGINT` | NOT NULL | 결제 통화의 최종 부담액 |
| `expense_share_amount.krw_amount` | `BIGINT` | NOT NULL | 원화로 환산한 최종 부담액. 1원 단위 |

- 결제 통화 금액 컬럼의 `BIGINT`는 [결제 통화의 최소 단위](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/expense.md#환산과-자투리)의 정수다. KRW 12000은 12000, USD 12.34는 1234로 저장한다.
- `krw_amount` 컬럼의 `BIGINT`는 1원 단위의 정수다.
- 서버는 품목의 `sort_order`를 요청한 품목 순서대로 0부터 매긴다.
- `expense_item_member`는 `(expense_item_id, trip_member_id)` 조합을 한 행만 둔다.
- `expense_share_amount`는 `(expense_id, trip_member_id)` 조합을 한 행만 둔다.
- 전체 1/N 지출이면 서버는 `expense_item` 행 없이 선택한 참여자별 부담액을 `expense_share_amount`에 저장한다.
- 전체 1/N 지출이면 서버는 `expense.discount_amount`를 0으로 저장하므로 `expense.original_amount`는 `expense.amount`와 같다. 이유: [ADR expense-no-total-discount-on-equal-split](../adr/2026-12-05-expense-no-total-discount-on-equal-split.md)
- 서버는 전체 1/N의 전체 할인을 거절하기 전에 저장한 행의 `discount_amount`와 `original_amount`를 지출을 수정할 때까지 바꾸지 않는다.
- 품목별 지출이면 서버는 품목과 부담자 연결을 저장하고, 참여자별 합계를 `expense_share_amount`에 저장한다.
- 서버는 결제 시각, 시간대, 현재 위치와 국가코드를 저장하지 않는다.
- 서버는 등록 시각 `created_at`과 결제 날짜 `paid_date`를 구분해 저장한다.
- 지출을 저장하면 서버는 적용한 환율의 출처와 기준일을 `exchange_rate_source`, `exchange_rate_provider`, `exchange_rate_base_date`에 함께 보존한다([저장된 지출과 정산](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/exchange-rate.md#저장된-지출과-정산)).
- `expense.settlement_id`의 점유와 해제는 [정산 준비 잠금](settlement.md#정산-준비-잠금)을 따른다.

### 처리 흐름

다음은 지출 생성 요청의 처리 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: POST /api/v1/trips/{tripId}/expenses
    Server->>Server: 참여, 여행 확정 여부와 소속 검증
    Server->>Server: 금액 검증과 부담액 계산
    Server->>DB: BEGIN
    Server->>DB: 지출, 품목, 부담자 연결과 최종 부담액 저장
    alt 모든 저장 성공
        Server->>DB: COMMIT
        Server-->>App: 201 저장 결과
    else 하나라도 실패
        Server->>DB: ROLLBACK
        Server-->>App: 오류 응답
    end
```

- 부담액 계산 결과를 확인하는 단계는 앱이 계산하며, 서버는 저장 요청을 받기 전까지 호출되지 않는다. 이유: [ADR expense-server-computes-shares](../adr/2026-11-30-expense-server-computes-shares.md)
- 서버는 요청자의 여행 참여, 여행 확정 여부, 결제자와 부담자의 같은 여행 소속을 복합 FK 없이 서버에서 검증한다.
- 서버는 저장 요청에 계산 결과를 받지 않고 참여자별 부담액과 원화 환산액을 직접 계산한다. 이유: [ADR expense-server-computes-shares](../adr/2026-11-30-expense-server-computes-shares.md)
- 서버는 요청의 `amount`와 할인액으로 할인 전 총액을 계산한다. 이유: [ADR expense-amount-after-discount](../adr/2026-12-01-expense-amount-after-discount.md)
- 서버는 요청의 `exchangeRate`를 `expense.exchange_rate`에 저장하고 적용한다.
- 외화 지출의 `exchangeRateSource`가 `AUTO`이면 서버는 요청의 `exchangeRateProvider`와 `exchangeRateBaseDate`를 `expense.exchange_rate_provider`와 `expense.exchange_rate_base_date`에 저장한다.
- `exchangeRateSource`가 `MANUAL`이거나 결제 통화가 `KRW`이면 서버는 `expense.exchange_rate_provider`와 `expense.exchange_rate_base_date`를 NULL로 저장한다.
- 서버는 `reference_exchange_rate`를 조회하지 않고 `exchangeRate`를 고시 환율과 대조하지 않으며, 지출을 저장하거나 수정할 때 고시 기관 API를 호출하지 않는다. 이유: [ADR expense-store-exchange-rate-as-sent](../adr/2026-12-10-expense-store-exchange-rate-as-sent.md)
- 서버는 같은 저장 요청의 중복 반영을 [지출 생성 멱등성](#지출-생성-멱등성)으로 막는다.
- 지출 생성 요청에 `expenseDraftId`가 있으면 서버는 같은 트랜잭션에서 그 지출 임시저장본을 삭제한다([지출 임시저장본](#지출-임시저장본)).
- 지출을 수정하면 서버는 생성과 같은 계산 기준과 환율 적용 방식을 쓴다.
- 지출 수정 API는 `PUT`으로 수정할 수 있는 입력값 전체를 받는다.
- 지출을 수정하면 서버는 기존 품목, 품목별 부담자 연결과 최종 부담액을 모두 삭제하고 요청대로 다시 저장한다. 이유: [ADR expense-update-by-replacing-items](../adr/2026-11-28-expense-update-by-replacing-items.md)
- 서버가 품목을 다시 저장하므로 지출을 수정할 때마다 `expense_item.id`가 바뀐다.

서버는 부담액을 계산할 때 이 순서를 따른다.

1. 금액과 환율의 범위, 부담자를 검증한다.
2. 금액을 결제 통화의 최소 단위 정수로 바꾼다.
3. 전체 1/N 지출이면 전체 할인액이 0인지 검증한다.
4. 요청의 `amount`를 최종 결제액으로 하고, 최종 결제액에 할인액을 더해 할인 전 총액을 구한다.
5. 상품 할인이 품목 금액보다 크지 않은지, 할인 전 총액의 자릿수, 품목별 지출의 품목 금액 합계를 이 순서로 검증한다.
6. 참여자별 부담 비율을 구한다.
7. 최종 결제액을 부담 비율대로 나누고 자투리를 배정한다.
8. 최종 결제액을 원화로 환산한다.
9. 원화 환산액을 결제 통화 부담액의 비율대로 나누고 자투리를 배정한다.

다음 표는 분배 방식별 할인 전 총액이다.

| 분배 방식 | 할인 전 총액 |
| --- | --- |
| 전체 1/N | `amount` |
| 품목별 | `amount + SUM(품목 discount_amount) + expense.discount_amount` |

- 서버는 요청의 `amount`를 `expense.amount`에, 계산한 할인 전 총액을 `expense.original_amount`에 저장한다.
- 상품 할인은 `expense_item.discount_amount`에만 저장하고, 할인 전 총액을 구할 때 한 번만 더한다.
- 품목별 지출이면 서버는 `SUM(품목 amount)`가 할인 전 총액과 같은지 검증한다. 이 조건은 `SUM(품목 amount - 품목 discount_amount) - expense.discount_amount = amount`와 같다.
- 부담 비율의 정의는 [분배와 할인](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/expense.md#분배와-할인)을, 자투리의 배정 순서와 원화 반올림은 [환산과 자투리](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/expense.md#환산과-자투리)를 따른다.
- 서버는 품목마다 부담자 수의 최소공배수를 곱해 부담 비율을 정수로 구하므로, 비율을 구하는 단계에서 반올림하지 않는다.
- 서버는 금액에 부담 비율을 곱해 비율의 합으로 나눈 몫을 먼저 배정하고, 남은 최소 단위를 나머지가 큰 참여자부터 1씩 더한다.
- 서버는 원화 환산액의 반올림에 `HALF_UP`을 쓴다.

다음은 저장 결과를 보여 주는 가상 예시다.

```text
1. 민지가 12,000원짜리 식사를 결제하고 지훈, 서연과 전체 1/N으로 나눈다. 할인과 환산은 없다.
   결과: `expense` 한 행(결제자 민지, `amount = 12000`, `currency = KRW`, `exchange_rate = 1`)과 `expense_share_amount` 세 행(각 4,000원)을 저장한다. `expense_item`과 `expense_item_member`에는 행을 만들지 않는다.

2. 민지와 지훈이 8,000원짜리 피자를 나누고 민지만 4,000원짜리 음료를 마신다. 피자에만 상품 할인 2,000원이 있어 기록자는 결제 금액 10,000원을 입력한다.
   결과: `expense.amount = 10000`, `expense.discount_amount = 0`이고, 서버가 계산한 `expense.original_amount = 12000`이다. 피자 행의 `discount_amount`는 2,000원이다. 부담액은 민지 7,000원, 지훈 3,000원이다.

3. 2번 지출에 전체 할인 1,000원이 더 있어 기록자는 결제 금액 9,000원을 입력한다.
   결과: 서버가 계산한 `expense.original_amount`는 12,000원이다. 민지의 할인액은 700원, 지훈은 300원이다. 최종 부담액은 민지 6,300원, 지훈 2,700원이고 합계는 최종 결제액 9,000원이다.

4. 민지(`trip_member_id = 3`), 지훈(`5`), 서연(`9`)이 10,000원을 전체 1/N으로 나눈다.
   결과: 3,333원씩 배정하면 1원이 남는다. 세 참여자의 나머지가 같으므로 `trip_member_id`가 가장 작은 민지가 1원을 더 받는다. 부담액은 민지 3,334원, 지훈 3,333원, 서연 3,333원이다.

5. 4번의 세 사람이 USD 10.00을 환율 1,380.55로 전체 1/N으로 나눈다.
   결과: 결제 통화 부담액은 민지 3.34달러, 지훈 3.33달러, 서연 3.33달러다. 원화 환산액 13,805.5원을 반올림해 `krw_amount = 13806`이다. 13,806원을 334:333:333으로 나누면 몫은 4,611원, 4,597원, 4,597원이고 1원이 남는다. 나머지가 큰 지훈과 서연 중 `trip_member_id`가 작은 지훈이 1원을 받는다. 원화 부담액은 민지 4,611원, 지훈 4,598원, 서연 4,597원이다.
```

### 트랜잭션과 동시성

- 서버는 지출, 품목, 품목별 부담자 연결과 최종 부담액을 한 트랜잭션에서 저장한다.
- 서버는 커밋에 성공한 뒤에만 저장 결과를 반환한다.
- 지출을 수정하면 서버는 [지출 수정 잠금](#지출-수정-잠금)을 검증한 트랜잭션에서 지출과 종속 데이터를 갱신하고 잠금을 해제한다.

### 실패 처리

- 저장 중 하나라도 실패하면 서버는 같은 트랜잭션에서 저장한 지출, 품목, 부담자 연결과 부담액을 모두 롤백한다.
- 외화 지출의 `exchangeRateSource`가 `AUTO`인데 `exchangeRateProvider`나 `exchangeRateBaseDate`가 없으면 서버는 지출을 저장하지 않고 `400`으로 거절한다.
- `exchangeRateProvider`가 공백뿐이거나 50자를 넘으면 서버는 지출을 저장하지 않고 `400`으로 거절한다.
- `exchangeRateBaseDate`가 `paidDate`보다 늦거나 `paidDate`보다 7일을 넘게 이르면 서버는 지출을 저장하지 않고 `400`으로 거절한다.
- `exchangeRateSource`가 `MANUAL`이거나 결제 통화가 `KRW`인데 `exchangeRateProvider`나 `exchangeRateBaseDate`를 보내면 서버는 지출을 저장하지 않고 `400`으로 거절한다.
- 입력 금액이 [분배와 할인](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/expense.md#분배와-할인)이나 [환산과 자투리](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/expense.md#환산과-자투리)의 기준을 벗어나면 서버는 지출을 저장하지 않는다. 오류 응답은 [EXP-03 지출 생성](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/api-spec/expense.md#exp-03-지출-생성)을 따른다.

### 검증

- 할인과 자투리를 반영해도 참여자별 부담액의 합계는 최종 결제액과 같다.
- 계산한 할인 전 총액의 정수부가 10자리를 넘으면 서버는 지출을 저장하지 않고 `400`을 반환한다.
- 전체 1/N 지출의 `discountAmount`가 0이 아니면 서버는 지출을 저장하지 않고 `400`을 반환한다.
- 품목별 지출의 품목 금액 합계가 할인 전 총액과 다르면 서버는 지출을 저장하지 않고 `400 EXPENSE_AMOUNT_MISMATCH`를 반환한다.
- 같은 입력으로 두 번 계산하면 서버는 같은 부담액을 저장한다.
- 10,000원을 세 명이 전체 1/N으로 나누면 서버는 `trip_member_id`가 가장 작은 참여자에게 3,334원을 저장한다.
- 외화 지출에서 참여자별 `krw_amount`의 합계는 `expense.krw_amount`와 같다.
- 부담액 저장이 실패하면 서버는 같은 요청의 지출과 품목도 저장하지 않는다.
- 외화 지출을 `AUTO`로 저장하면 서버는 요청의 `exchangeRate`, `exchangeRateProvider`와 `exchangeRateBaseDate`를 지출에 저장한다.
- `AUTO`인 외화 지출의 `exchangeRateBaseDate`가 `paidDate`보다 늦으면 서버는 지출을 저장하지 않고 `400`을 반환한다.
- `AUTO`인 외화 지출의 `exchangeRateBaseDate`가 `paidDate`보다 7일을 넘게 이르면 서버는 지출을 저장하지 않고 `400`을 반환한다.
- `AUTO`인 외화 지출에 `exchangeRateProvider`나 `exchangeRateBaseDate`가 없으면 서버는 지출을 저장하지 않고 `400`을 반환한다.
- `MANUAL` 지출이나 원화 지출을 저장하면 서버는 `exchange_rate_provider`와 `exchange_rate_base_date`를 NULL로 저장한다.
- `MANUAL` 지출에 `exchangeRateProvider`를 보내면 서버는 지출을 저장하지 않고 `400`을 반환한다.
- 지출을 저장하는 동안 서버는 고시 기관 API를 호출하지 않고 `reference_exchange_rate`를 조회하지 않는다.
- 지출을 저장한 뒤 개인 환율 기록을 등록하거나 삭제해도 서버는 저장한 지출의 `exchange_rate`와 부담액을 바꾸지 않는다.

## 지출 생성 멱등성

앱은 지출 생성 요청의 `Idempotency-Key` 헤더에 UUID 형식의 고유키를 보내고, 서버는 같은 회원이 같은 여행에서 같은 키로 다시 보낸 요청에 처음 만든 지출을 반환한다.

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `expense.idempotency_key` | `UUID` | NOT NULL, UNIQUE `uq_expense_idempotency_key` | 앱이 만든 지출 생성 고유키 |

- 서버는 고유키를 지출 생성에만 쓴다.
- 서버는 키 하나로 지출 하나만 만든다.
- 서버는 고유키를 만료 없이 지출과 함께 보관한다.
- 서버는 키를 사용한 회원을 그 키로 만든 지출의 `created_by_trip_member_id`로 확인한다.

### 처리 흐름

다음은 지출 생성 요청의 고유키 처리 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: POST /api/v1/trips/{tripId}/expenses
    Server->>Server: 인증과 본문 형식 검증
    Server->>DB: 여행과 요청자의 참여 확인
    Server->>DB: 고유키로 지출 조회
    alt 기존 지출 없음
        Server->>Server: 여행 확정, 결제자와 부담자, 금액 검증
        Server->>DB: 지출, 종속 데이터와 고유키 저장
        alt 저장 성공
            Server-->>App: 201 Created
        else 고유키 UNIQUE 위반
            Server->>DB: 새 트랜잭션에서 고유키로 지출 조회
            Server-->>App: 201 Created 또는 409 EXPENSE_IDEMPOTENCY_KEY_REUSED
        end
    else 기존 지출 있음
        Server-->>App: 201 Created 또는 409 EXPENSE_IDEMPOTENCY_KEY_REUSED
    end
```

- 앱은 저장 시도마다 새 키를 만든다.
- 응답을 받지 못해 같은 저장을 다시 보낼 때만 앱은 같은 키를 쓴다.
- 서버는 본문 형식 검증, 여행과 참여 확인을 고유키 조회보다 먼저 실행한다.
- 서버는 여행 확정 여부, 결제자와 부담자, 금액의 검증을 고유키 조회 뒤에 실행한다.
- 서버는 같은 키의 요청을 같은 저장 요청의 재시도로 보고 처음 요청의 본문과 비교하지 않는다. 이유: [ADR expense-idempotency-no-body-compare](../adr/2026-11-26-expense-idempotency-no-body-compare.md)
- 고유키로 찾은 지출을 같은 여행에서 같은 회원이 기록했고 삭제하지 않았으면 서버는 `201 Created`, `Location`과 그 지출의 현재 상세를 반환한다.
- 서버는 잠금 토큰과 저장 요청의 고유키를 섞어 쓰지 않는다.

다음은 커밋한 뒤 앱이 응답을 받지 못한 상황의 가상 예시다.

```text
1. 민지가 숙소비 저장을 누르고 앱이 고유키 `save-A`를 보낸다. 서버는 지출 501을 저장해 커밋했지만 앱은 응답을 받지 못한다.
   결과: 지출 501이 한 건 저장되어 있다.

2. 앱이 같은 숙소비 저장을 `save-A`로 다시 보낸다.
   결과: 서버는 새 지출을 만들지 않고 지출 501의 현재 상세를 `201 Created`로 반환한다. 숙소비는 한 건만 남는다.
```

### 트랜잭션과 동시성

- 서버는 처음 처리하는 요청의 지출, 종속 데이터와 고유키를 한 트랜잭션에서 저장한다.
- 서버는 지출 생성 처리 전체를 한 트랜잭션으로 묶지 않는다. PostgreSQL은 오류가 난 트랜잭션에서 조회를 실행할 수 없기 때문이다.
- 서버는 고유키를 사전에 조회한 결과만으로 같은 키의 동시 요청을 막지 않는다.
- 고유키 중복으로 저장에 실패하면 서버는 그 트랜잭션을 롤백한다.
- 롤백한 뒤 서버는 새 트랜잭션에서 고유키로 지출을 다시 조회한다.
- 같은 키의 요청이 동시에 오면 서버는 지출을 하나만 만든다.
- 같은 키의 동시 요청 중 늦게 처리한 요청에 서버는 재요청과 같은 응답을 보낸다.

### 실패 처리

- 키가 없거나 UUID 형식이 아니면 서버는 `400`으로 거절한다.
- 요청자가 여행에 참여 중이 아니면 서버는 같은 키의 재요청이어도 `403`으로 거절한다.
- 다른 회원이나 다른 여행에서 사용한 키이면 서버는 기존 지출 정보를 반환하지 않고 `409 EXPENSE_IDEMPOTENCY_KEY_REUSED`로 거절한다.
- 그 키로 만든 지출이 삭제되었으면 서버는 `409 EXPENSE_IDEMPOTENCY_KEY_REUSED`로 거절한다.
- 다시 조회했을 때 지출 행이 없으면 서버는 `409 EXPENSE_IDEMPOTENCY_KEY_REUSED`로 거절한다.
- 위반한 제약이 `uq_expense_idempotency_key`일 때만 서버는 고유키 중복으로 판단한다.
- 지출, 품목이나 부담액의 저장이 롤백되면 서버는 고유키를 성공한 요청으로 남기지 않는다.

### 검증

- 같은 고유키의 요청이 동시에 오면 서버는 지출을 한 건만 저장한다.
- 커밋한 뒤 응답을 받지 못한 요청을 같은 고유키로 다시 보내면 서버는 지출을 추가로 저장하지 않는다.
- 전체 롤백된 요청을 같은 고유키로 다시 보내면 서버는 지출을 저장한다.
- 다른 회원이 사용한 키로 요청하면 서버는 `409 EXPENSE_IDEMPOTENCY_KEY_REUSED`로 거절한다.
- 같은 회원이 같은 키로 본문 값을 바꿔 요청하면 서버는 처음 만든 지출을 반환한다.

## 지출 수정 잠금

서버는 수정 소유자, 토큰과 만료 시각을 `expense` 행에 저장하고, 조건부 갱신에 성공한 요청에만 지출 수정을 허용한다.
잠금의 유효 시간과 연장 단위는 [수정과 잠금](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/expense.md#수정과-잠금)을 따른다.

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `expense.edit_lock_owner_trip_member_id` | `BIGINT` | NULL, FK `trip_member.id` | 수정 잠금 소유자. NULL이면 수정 잠금이 없음 |
| `expense.edit_lock_expires_at` | `TIMESTAMPTZ` | NULL | 수정 잠금 만료 시각. NULL이면 수정 잠금이 없음 |
| `expense.edit_lock_token` | `UUID` | NULL | 수정 작업을 식별하는 잠금 토큰. NULL이면 수정 잠금이 없음 |

- 수정 잠금이 없으면 소유자, 만료 시각과 토큰은 모두 NULL이다.
- 수정 잠금이 있으면 소유자, 만료 시각과 토큰은 모두 값이 있다.
- 서버는 잠금을 해제하거나 교체할 때 소유자, 만료 시각과 토큰을 함께 바꾼다.
- 서버는 수정을 시작할 때마다 토큰을 새로 발급한다.
- 토큰은 인증과 권한 검증을 대체하지 않는다.
- 서버는 잠금 칼럼만 바꾸는 획득, 연장과 해제에서 `updated_at`을 바꾸지 않는다. 이유: [ADR expense-lock-keeps-updated-at](../adr/2026-12-09-expense-lock-keeps-updated-at.md)

### 처리 흐름

다음은 수정 잠금의 획득부터 수정 저장까지의 호출 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: POST /api/v1/trips/{tripId}/expenses/{expenseId}/edit-lock
    Server->>DB: 조건부 UPDATE로 수정 잠금 획득
    alt 한 건 갱신
        Server-->>App: 획득 성공, 토큰과 만료 시각
    else 0건 갱신
        Server-->>App: 수정 진입 불가
    end
    App->>Server: PATCH /api/v1/trips/{tripId}/expenses/{expenseId}/edit-lock
    Server->>DB: 소유자, 토큰과 미만료 조건으로 만료 시각 연장
    Server-->>App: 연장 결과
    App->>Server: PUT /api/v1/trips/{tripId}/expenses/{expenseId}
    Server->>DB: BEGIN
    Server->>DB: 소유자, 토큰과 미만료 조건으로 지출 갱신
    Server->>DB: 기존 품목, 부담자 연결과 최종 부담액 삭제
    Server->>DB: 요청한 품목, 부담자 연결과 최종 부담액 저장
    Server->>DB: 소유자와 토큰 조건으로 수정 잠금 해제
    Server->>DB: COMMIT
    Server-->>App: 수정 완료
```

- 서버는 요청자가 지출의 기록자나 관리자인지 검증한다.
- 서버는 `:now`와 `:expires_at`을 앱의 입력이 아니라 서버 시각으로 계산한다.
- 획득할 때 `:expires_at`은 `:now`에 잠금의 유효 시간을 더하고 초 단위로 내린 값이다.
- 연장할 때 서버는 요청마다 기존 `edit_lock_expires_at`에 연장 단위 `:extension`을 더한다.
- 같은 사용자라도 서버는 유효한 잠금을 새 획득 요청으로 덮어쓰지 않는다. 앱은 기존 토큰으로 연장한다.
- 수정 화면을 나가면 앱은 `DELETE /api/v1/trips/{tripId}/expenses/{expenseId}/edit-lock`으로 잠금을 해제한다.
- 같은 사용자의 요청도 다른 작업일 수 있으므로, 서버는 잠금을 해제할 때 사용자 ID와 토큰을 함께 비교한다.

### 쿼리

서버는 수정 권한을 검증한 뒤 아래 쿼리를 단독 트랜잭션에서 실행한다.
다음 쿼리는 정산 점유가 없고 유효한 수정 잠금이 없는 지출의 수정 잠금을 획득한다.

```sql
-- 수정 잠금 획득
UPDATE expense
SET edit_lock_owner_trip_member_id = :requester_trip_member_id,
    edit_lock_token = :new_token,
    edit_lock_expires_at = :expires_at
WHERE id = :expense_id
  AND trip_id = :trip_id
  AND deleted_at IS NULL
  AND settlement_id IS NULL
  AND (
      edit_lock_expires_at IS NULL
      OR edit_lock_expires_at <= :now
  )
RETURNING id, edit_lock_token, edit_lock_expires_at;
```

서버는 아래 쿼리를 단독 트랜잭션에서 실행한다.
다음 쿼리는 소유자와 토큰이 맞고 만료되지 않은 수정 잠금의 만료 시각을 늘린다.

```sql
-- 수정 잠금 연장
UPDATE expense
SET edit_lock_expires_at = edit_lock_expires_at + :extension
WHERE id = :expense_id
  AND trip_id = :trip_id
  AND deleted_at IS NULL
  AND settlement_id IS NULL
  AND edit_lock_owner_trip_member_id = :requester_trip_member_id
  AND edit_lock_token = :token
  AND edit_lock_expires_at > :now
RETURNING id, edit_lock_expires_at;
```

서버는 연장 요청마다 기존 만료 시각에 연장 단위를 더하므로, 늦게 도착한 연장 요청도 만료 시각을 줄이지 않는다.

서버는 수정할 수 있는 결제 정보 전체와 부담액을 아래 쿼리와 같은 조건으로 갱신한다.
다음은 수정 저장 트랜잭션의 첫 단계에서 소유자, 토큰과 만료 조건을 다시 검사하며 지출명과 금액을 바꾸는 축약 쿼리다.

```sql
-- 수정 저장의 지출 갱신
UPDATE expense
SET name = :name,
    original_amount = :original_amount,
    discount_amount = :discount_amount,
    amount = :amount,
    krw_amount = :krw_amount,
    updated_at = :now
WHERE id = :expense_id
  AND trip_id = :trip_id
  AND deleted_at IS NULL
  AND settlement_id IS NULL
  AND edit_lock_owner_trip_member_id = :requester_trip_member_id
  AND edit_lock_token = :token
  AND edit_lock_expires_at > :now
RETURNING id;
```

서버는 아래 쿼리를 수정 저장 트랜잭션의 마지막 단계와 정상 이탈 요청에서 실행한다.
다음 쿼리는 소유자와 토큰이 맞을 때만 수정 잠금을 비운다.

```sql
-- 수정 잠금 해제
UPDATE expense
SET edit_lock_owner_trip_member_id = NULL,
    edit_lock_token = NULL,
    edit_lock_expires_at = NULL
WHERE id = :expense_id
  AND trip_id = :trip_id
  AND edit_lock_owner_trip_member_id = :requester_trip_member_id
  AND edit_lock_token = :token
RETURNING id;
```

해제 쿼리는 정산 점유를 조건에 넣지 않는다.
토큰이 맞는 해제 요청을 정산 점유 때문에 거절하지 않기 위해서다. 이유: [ADR expense-lock-release-idempotent](../adr/2026-12-09-expense-lock-release-idempotent.md)

### 트랜잭션과 동시성

- 서버는 수정 저장의 권한 검증, 지출 갱신, 종속 데이터 갱신과 잠금 해제를 한 트랜잭션에서 실행한다.
- 서버는 지출 갱신으로 얻은 행 잠금을 커밋할 때까지 유지한다.
- 서버는 수정 저장의 지출 조회와 지출 갱신을 다른 트랜잭션으로 나누지 않는다.
- 서버는 조건부 UPDATE 직전에 서버 시각을 한 번 구한다.
- 행 잠금을 기다리는 동안 다른 요청이 행을 바꾸면 서버는 바뀐 행으로 조건을 다시 확인해 조건에 맞지 않는 요청을 거절한다.
- 회원이 화면에서 지출을 편집하는 동안 서버는 DB 트랜잭션을 열어 두지 않는다.
- 정산 준비가 같은 지출을 점유하려고 경합하면 서버는 [수정과 정산 준비의 경합](settlement.md#수정과-정산-준비의-경합)을 따른다.

### 실패 처리

- `settlement_id`가 만료된 준비 정산을 가리키면 서버는 [만료된 정산 준비 정리](settlement.md#만료된-정산-준비-정리)를 거친 뒤 수정 잠금 획득을 다시 시도한다.
- 수정 잠금 획득의 갱신이 0건이고 지출에 정산 점유가 남아 있으면 서버는 `409 EXPENSE_SETTLEMENT_LOCKED`로 거절한다.
- 수정 잠금 획득의 갱신이 0건이고 그 사이 지출이 삭제되었으면 서버는 `404`로 거절한다.
- 수정 잠금 획득의 갱신이 0건이고 다른 사유가 없으면 서버는 유효한 잠금이 있다고 보고 `409 EXPENSE_EDIT_LOCKED`로 거절한다.
- 수정 잠금 연장의 갱신이 0건이면 서버는 기존 토큰의 수정 권한을 인정하지 않고 `409 EXPENSE_EDIT_LOCK_INVALID`로 거절한다.
- 만료된 토큰으로 연장을 요청하면 서버는 잠금을 되살리지 않는다. 앱은 수정 잠금을 다시 획득해야 한다.
- 서버는 수정 입력과 금액을 검증한 뒤 조건부 UPDATE로 잠금과 점유를 확인한다. 이유: [ADR expense-update-validation-before-conflict](../adr/2026-12-05-expense-update-validation-before-conflict.md)
- 수정 저장의 지출 갱신이 0건이면 서버는 트랜잭션을 롤백한다.
- 수정 저장의 지출 갱신이 0건이고 지출에 정산 점유가 있으면 서버는 `409 EXPENSE_SETTLEMENT_LOCKED`로 거절한다.
- 수정 저장의 지출 갱신이 0건이고 그 사이 지출이 삭제되었으면 서버는 `404`로 거절한다.
- 수정 저장의 지출 갱신이 0건이고 다른 사유가 없으면 서버는 `409 EXPENSE_EDIT_LOCK_INVALID`로 거절한다.
- 수정 저장 트랜잭션에서 수정 잠금 해제의 갱신이 0건이면 서버는 그 트랜잭션을 롤백한다.
- 수정 저장 중 종속 데이터의 삭제나 저장이 실패하면 서버는 지출 갱신, 기존 종속 데이터의 삭제와 잠금 해제를 함께 롤백한다.
- 정상 이탈 요청에서 해제의 갱신이 0건이고 다른 토큰이나 다른 회원의 유효한 잠금이 있으면 서버는 그 잠금을 유지하고 `409 EXPENSE_EDIT_LOCK_INVALID`로 거절한다.
- 정상 이탈 요청에서 해제의 갱신이 0건이고 유효한 잠금이 없으면 서버는 같은 요청의 재시도로 보고 `204`로 응답한다.

다음은 이전 토큰의 해제 요청이 늦게 도착한 가상 예시다.

```text
1. 민지가 지출 101의 수정 잠금을 획득한다.
   결과: 소유자 민지, 토큰 `edit-A`가 저장된다.

2. `edit-A`가 만료된 뒤 민지가 다시 수정 잠금을 획득한다.
   결과: 소유자 민지, 토큰 `edit-B`가 저장된다.

3. 첫 화면에서 보낸 `edit-A`의 해제 요청이 늦게 도착한다.
   결과: 토큰이 달라 0건 갱신이며 `edit-B`가 유지된다. 서버는 `409 EXPENSE_EDIT_LOCK_INVALID`로 응답한다.
```

### 검증

- 같은 사용자가 수정 잠금을 다시 획득한 뒤 이전 토큰으로 해제하거나 저장하면 서버는 새 작업의 잠금과 데이터를 바꾸지 않는다.
- 만료된 수정 토큰으로 연장하면 서버는 잠금을 되살리지 않는다.
- 두 회원이 같은 지출의 수정 잠금을 동시에 요청하면 서버는 한 회원에게만 잠금을 준다.
- 같은 잠금을 두 번 연장하면 서버는 만료 시각을 4분 늘린다.
- 유효한 잠금이 없을 때 해제를 요청하면 서버는 `204`로 응답한다.
- 수정 저장 중 품목 저장이 실패하면 서버는 기존 지출, 품목, 품목별 부담자 연결, 최종 부담액과 수정 잠금을 그대로 둔다.
- 품목별 지출을 전체 1/N으로 수정하면 서버는 그 지출의 `expense_item`과 `expense_item_member` 행을 모두 삭제한다.
- 전체 1/N 지출의 수정 요청에 0이 아닌 `discountAmount`가 있으면 서버는 기존 지출과 수정 잠금을 그대로 두고 `400`을 반환한다.
- `discount_amount`가 0이 아닌 전체 1/N 지출을 `discountAmount` 없이 수정하면 서버는 `discount_amount`를 0으로, `original_amount`를 `amount`와 같게 저장한다.
- 수정 저장에 성공한 뒤 같은 토큰으로 다시 저장을 요청하면 서버는 `409 EXPENSE_EDIT_LOCK_INVALID`로 거절한다.

## 지출 삭제

서버는 `expense.deleted_at`에 삭제 시각을 기록하는 논리 삭제로 지출을 삭제한다.
서버는 정산 점유와 유효한 수정 잠금이 없는 지출만 조건부 UPDATE 한 번으로 삭제한다.
삭제 권한과 삭제할 수 없는 지출은 [등록과 권한](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/expense.md#등록과-권한)을 따른다.

### 처리 흐름

다음은 지출 삭제 요청의 처리 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: DELETE /api/v1/trips/{tripId}/expenses/{expenseId}
    Server->>DB: BEGIN
    Server->>DB: 여행, 지출과 요청자의 삭제 권한 확인
    Server->>DB: 정산 점유와 유효한 수정 잠금이 없는 조건으로 지출 삭제
    opt 만료된 정산 준비가 점유해 삭제하지 못함
        Server->>DB: 만료된 준비 정리 후 같은 조건으로 삭제 한 번 재시도
    end
    alt 한 건 갱신
        Server->>DB: COMMIT
        Server-->>App: 204 No Content
    else 0건 갱신
        Server->>DB: 지출 다시 조회
        Server->>DB: ROLLBACK
        Server-->>App: 404 또는 409 오류 응답
    end
```

- 서버는 `:now`를 앱의 입력이 아니라 서버 시각으로 구한다.
- 서버는 삭제한 지출의 품목, 품목별 부담자 연결, 최종 부담액과 생성 고유키를 지우지 않는다.
- 서버는 여행 목록과 상세에서 참여자의 누적액을 합산할 때 삭제한 지출의 `expense_share_amount` 행을 더하지 않는다.
- 삭제한 지출의 생성 고유키로 지출 생성을 다시 요청하면 서버는 [지출 생성 멱등성](#지출-생성-멱등성)의 실패 처리에 따라 거절한다.

### 쿼리

서버는 삭제 권한을 확인한 트랜잭션에서 아래 쿼리를 실행한다.
다음 쿼리는 정산 점유가 없고 유효한 수정 잠금이 없는 지출에 삭제 시각과 수정 시각을 같은 값으로 기록한다.

```sql
-- 지출 삭제
UPDATE expense
SET deleted_at = :now,
    updated_at = :now
WHERE id = :expense_id
  AND trip_id = :trip_id
  AND deleted_at IS NULL
  AND settlement_id IS NULL
  AND (
      edit_lock_expires_at IS NULL
      OR edit_lock_expires_at <= :now
  )
RETURNING id;
```

삭제 쿼리는 수정 잠금 획득 쿼리와 같은 점유 조건을 검사한다.
삭제 쿼리는 수정 잠금의 소유자를 조건에 넣지 않는다.
요청한 회원의 유효한 잠금이 있어도 지출을 삭제하지 않기 위해서다. 이유: [ADR expense-delete-rejected-while-locked](../adr/2026-11-28-expense-delete-rejected-while-locked.md)

### 트랜잭션과 동시성

- 서버는 삭제 권한 확인, 지출 삭제와 갱신이 0건일 때의 지출 조회를 한 트랜잭션에서 실행한다.
- 서버는 지출을 조회한 결과로 삭제 여부를 정하지 않고, 조건부 UPDATE의 결과로 정한다.
- 서버는 커밋에 성공한 뒤에만 `204`를 반환한다.
- 같은 지출의 수정 잠금 획득, 수정 저장이나 정산 준비와 경합하면 서버는 [수정과 정산 준비의 경합](settlement.md#수정과-정산-준비의-경합)을 따른다.

### 실패 처리

- 만료된 준비 정산의 점유로 삭제하지 못하면 서버는 [만료된 정산 준비 정리](settlement.md#만료된-정산-준비-정리)를 거친 뒤 같은 조건으로 삭제를 한 번 다시 시도한다. 이유: [ADR settlement-cleanup-before-expense-delete](../adr/2026-12-08-settlement-cleanup-before-expense-delete.md)
- 최종 갱신이 0건이면 서버는 트랜잭션을 롤백한다.
- 지출 삭제의 갱신이 0건이고 지출에 정산 점유가 남아 있으면 서버는 `409 EXPENSE_SETTLEMENT_LOCKED`로 거절한다.
- 지출 삭제의 갱신이 0건이고 그 사이 지출이 삭제되었으면 서버는 `404`로 거절한다.
- 지출 삭제의 갱신이 0건이고 다른 사유가 없으면 서버는 유효한 수정 잠금이 있다고 보고 `409 EXPENSE_EDIT_LOCKED`로 거절한다.

### 검증

- 기록자가 지출을 삭제하면 서버는 그 지출의 `deleted_at`과 `updated_at`에 같은 시각을 기록한다.
- 지출을 삭제해도 서버는 그 지출의 `expense_item`, `expense_item_member`, `expense_share_amount` 행과 `idempotency_key`를 그대로 둔다.
- 만료되지 않은 수정 잠금이 있으면 잠금을 획득한 회원이 삭제를 요청해도 서버는 `409 EXPENSE_EDIT_LOCKED`로 거절한다.
- 수정 잠금의 만료 시각이 현재 시각과 같거나 지났으면 서버는 지출을 삭제한다.
- 만료된 준비가 점유한 지출에 다른 잠금이나 점유가 없으면 서버는 준비를 정리하고 지출을 삭제한다.
- 유효한 준비나 발행된 정산이 점유한 지출의 삭제를 요청하면 서버는 `409 EXPENSE_SETTLEMENT_LOCKED`로 거절한다.
- 같은 지출에 삭제와 수정 잠금 획득이 동시에 오면 서버는 둘 중 하나만 반영한다.
- 같은 지출의 삭제 요청이 동시에 두 번 오면 서버는 지출을 한 번만 삭제한다.
- 같은 지출의 삭제 요청이 동시에 두 번 오면 서버는 둘 중 한 요청을 `404`로 거절한다.
- 이미 삭제한 지출을 다시 삭제하면 서버는 처음 삭제 시각을 바꾸지 않는다.

## 영수증 이미지 처리

서버는 앱에서 받은 영수증 이미지를 인식 Port로 보내고, Gemini Adapter가 Gemini API로 지출 정보를 추출한다.
인식 엔진을 바꿔도 서버는 API, 인식 결과 모델과 오류 코드를 바꾸지 않는다. 이유: [ADR expense-receipt-engine-behind-port](../adr/2026-11-26-expense-receipt-engine-behind-port.md)
서버는 영수증 이미지를 메모리에서만 처리한다. 이유: [ADR expense-receipt-image-memory-only](../adr/2026-11-23-expense-receipt-image-memory-only.md)

### 처리 흐름

다음은 영수증 인식의 호출 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant Gemini as Gemini API

    App->>Server: POST /api/v1/trips/{tripId}/receipt-recognitions
    Server->>Server: 이미지 형식, 참여와 여행 확정 확인
    Server->>Gemini: generateContent 요청
    alt 영수증 인식 성공
        Gemini-->>Server: 응답 스키마에 맞춘 JSON
        Server->>Server: 금액 범위와 분배 방식 반영
        Server-->>App: 200 인식 결과
    else 영수증이 아님
        Gemini-->>Server: 영수증 아님 표시
        Server-->>App: 400 EXPENSE_NOT_RECEIPT
    else 장애나 시간 초과
        Server-->>App: 503 EXPENSE_RECOGNITION_UNAVAILABLE
    end
```

- 서버는 Gemini API를 결제를 연결한 Cloud 프로젝트의 유료 티어로만 호출한다.
- 서버는 상태를 남기지 않는 `generateContent`를 쓰고 Interactions API를 쓰지 않는다. Interactions API는 유료 등급에서도 요청 내용을 기본 55일 저장하기 때문이다. 이유: [ADR expense-gemini-generate-content](../adr/2026-11-26-expense-gemini-generate-content.md)
- 서버는 Google 검색 그라운딩을 쓰지 않는다. 그라운딩은 요청 데이터를 30일 따로 보관하기 때문이다.
- 서버는 응답 형식을 JSON 스키마로 지정하고, 스키마에는 인식 결과 모델의 값과 영수증 여부만 넣는다.
- 서버는 이미지를 Gemini API에 보내기 전에 민감 정보를 가리지 않는다.
- 서버는 응답 스키마와 인식 결과 모델에 카드번호, 카드 승인번호, 영수증 번호, 카드사, 가맹점 사업자번호, 주소와 전화번호를 담을 필드를 두지 않는다.
- 서버는 카드번호, 카드 승인번호, 영수증 번호, 카드사, 가맹점 사업자번호, 주소와 전화번호를 저장하지 않는다.
- 서버는 영수증 이미지를 디스크와 Object Storage에 쓰지 않는다.
- 인식이 끝나면 서버는 원본 이미지를 버린다.
- 서버는 웹 서버 접근 로그와 애플리케이션 로그에 요청 본문을 남기지 않는다.
- 인식에 성공하면 서버는 로그에 모델 이름, 처리 시간, 인식하지 못한 항목의 이름과 품목 수만 남긴다.
- 인식에 실패하면 서버는 로그에 모델 이름, 실패 사유, HTTP 상태와 Gemini의 응답 중단 사유만 남긴다.
- 서버는 인식한 값, 인식 원문과 Gemini 오류 본문을 로그에 남기지 않는다.
- 서버는 Gemini 모델을 인식 품질이 높은 순서로 호출하고, 앞 모델의 호출이 실패하면 다음 모델로 한 번씩 호출한다. 한 모델이 과부하로 실패해도 인식을 마치기 위해서다. 이유: [ADR expense-gemini-model-fallback](../adr/2026-12-18-expense-gemini-model-fallback.md)
- 서버는 같은 모델의 호출을 재시도하지 않는다.
- 서버는 동시에 처리하는 영수증 인식 요청의 수를 제한한다.

수탁자와 국외 이전은 [개인정보 정책서](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/privacy.md#처리-위탁과-국외-이전)를, 서버 설정과 동시에 처리할 요청의 최대 수는 [운영 환경과 개인정보 보호](../operations/privacy.md#영수증-인식-경로의-서버-설정)를 따른다.

### 실패 처리

- 이미지의 Content-Type과 파일 앞부분의 형식 표시가 JPEG, PNG, HEIC, WebP 중 같은 형식을 가리키지 않으면 서버는 Gemini API를 호출하지 않고 `415 EXPENSE_RECEIPT_UNSUPPORTED`로 거절한다.
- Gemini API가 영수증이 아니라고 응답하면 서버는 `400 EXPENSE_NOT_RECEIPT`로 응답한다.
- 한 모델에 2초 안에 연결하지 못하거나 15초 안에 응답을 받지 못하거나, 오류나 JSON이 아닌 응답을 받으면 서버는 다음 모델을 호출한다.
- 마지막 모델까지 실패하면 서버는 `503 EXPENSE_RECOGNITION_UNAVAILABLE`로 응답한다.
- 모든 모델이 실패해도 서버는 Nginx 응답 대기 60초 안에 응답한다.
- API 키가 없거나 인식 엔진을 끄면 서버는 Gemini API를 호출하지 않고 `503 EXPENSE_RECOGNITION_UNAVAILABLE`로 응답한다.
- 외부 장애나 시간 초과가 생기면 서버는 빈 인식 결과로 대신 응답하지 않는다.

### 검증

- 실제 영수증 이미지를 업로드하면 서버는 요청을 처리하는 동안 Tomcat 임시 디렉터리에 파일을 만들지 않는다.
- 서버는 영수증 인식 응답에 카드번호, 카드 승인번호, 영수증 번호, 카드사, 가맹점 사업자번호, 주소와 전화번호를 담지 않는다.
- 영수증이 아닌 이미지를 보내면 서버는 `400 EXPENSE_NOT_RECEIPT`로 응답한다.
- 앞 모델이 실패하고 다음 모델이 성공하면 서버는 다음 모델의 인식 결과로 응답한다.
- 모든 모델이 15초 안에 응답하지 않으면 서버는 `503 EXPENSE_RECOGNITION_UNAVAILABLE`로 응답한다.

## 지출 임시저장본

서버는 회원이 `임시저장`으로 보낸 지출 입력값을 `expense_draft` 한 행에 저장한다.
서버는 지출 임시저장본을 지출 테이블과 분리해 저장하므로 지출 목록, 누적액과 정산의 쿼리는 지출 임시저장본을 읽지 않는다.
업무 규칙은 [임시 저장](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/expense.md#임시-저장)을 따른다.

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `expense_draft.trip_id` | `BIGINT` | NOT NULL, FK `trip.id` | 지출 임시저장본을 저장한 여행 |
| `expense_draft.created_by_trip_member_id` | `BIGINT` | NOT NULL, FK `trip_member.id` | 지출 임시저장본을 저장한 참여자 |
| `expense_draft.idempotency_key` | `UUID` | NOT NULL, UNIQUE `uq_expense_draft_idempotency_key` | 앱이 만든 지출 임시저장본 생성 고유키 |
| `expense_draft.name` | `VARCHAR(50)` | NOT NULL | 지출명 |
| `expense_draft.split_type` | `split_type` | NOT NULL | 분배 방식. `EQUAL`(전체 1/N)과 `ITEM`(품목별 분배) |
| `expense_draft.currency` | `CHAR(3)` | NULL | 결제 통화. NULL이면 입력하지 않음 |
| `expense_draft.paid_date` | `DATE` | NULL | 회원이 입력한 현지 결제 날짜. NULL이면 입력하지 않음 |
| `expense_draft.payment_method` | `payment_method` | NULL | 결제 수단. NULL이면 입력하지 않음 |
| `expense_draft.payer_trip_member_id` | `BIGINT` | NULL | 결제자로 고른 참여자의 ID. NULL이면 고르지 않음 |
| `expense_draft.amount` | `DECIMAL(12,2)` | NULL | 회원이 입력한 할인 후 결제액. NULL이면 입력하지 않음 |
| `expense_draft.discount_amount` | `DECIMAL(12,2)` | NULL | 회원이 입력한 전체 할인액. NULL이면 입력하지 않음 |
| `expense_draft.exchange_rate` | `DECIMAL(24,12)` | NULL | 결제 통화 1단위의 원화 금액. NULL이면 입력하지 않음 |
| `expense_draft.exchange_rate_source` | `rate_source` | NULL | 환율 결정 방식. NULL이면 입력하지 않음 |
| `expense_draft.exchange_rate_provider` | `VARCHAR(50)` | NULL | 자동 환율을 고시한 기관의 코드. NULL이면 받지 않음 |
| `expense_draft.exchange_rate_base_date` | `DATE` | NULL | 자동 환율의 실제 기준일. NULL이면 받지 않음 |
| `expense_draft.trip_member_ids` | `JSONB` | NOT NULL | 부담자로 고른 참여자 ID의 배열. 고르지 않았으면 빈 배열 |
| `expense_draft.items` | `JSONB` | NOT NULL | 회원이 입력한 품목의 배열. 입력하지 않았으면 빈 배열 |
| `expense_draft.created_at` | `TIMESTAMPTZ` | NOT NULL | 처음 임시 저장한 시각 |
| `expense_draft.updated_at` | `TIMESTAMPTZ` | NOT NULL | 마지막으로 임시 저장한 시각 |

- 서버는 지출 임시저장본의 품목과 부담자를 별도 테이블로 나누지 않고 `JSONB` 배열로 저장한다. 서버는 지출 임시저장본을 앱이 다시 채울 입력값으로만 쓰고 품목이나 부담자를 조건으로 조회하거나 합산하지 않기 때문이다.
- `trip_member_ids`는 여행 참여자 ID의 정수 배열이며 배열 순서는 요청에서 받은 순서다.
- `items`의 원소는 `name`, `original_name`, `amount`, `discount_amount`, `trip_member_ids` 키를 가진 객체이며 배열 순서는 요청에서 받은 품목 순서다. `original_name` 키가 없는 이전 임시저장본은 원문 이름이 없는 것으로 읽는다.
- 서버는 `items`의 금액을 소수점 이하 2자리 문자열로, 품목의 `trip_member_ids`를 정수 배열로, 입력하지 않은 값을 JSON `null`로 저장한다.
- 서버는 금액 컬럼에 회원이 입력한 값을 바꾸지 않고 저장한다. 결제 통화가 없을 수 있어 지출처럼 최소 단위의 정수로 바꾸지 않는다.
- `exchange_rate`의 타입은 `expense.exchange_rate`와 같다.
- 서버는 `payer_trip_member_id`와 부담자 ID에 FK를 두지 않는다. 결제자와 부담자의 소속과 참여 상태는 지출을 저장할 때 검증하기 때문이다.
- 서버는 부담액, 할인 전 총액과 원화 환산액을 지출 임시저장본에 저장하지 않는다.
- 서버는 `updated_at`을 생성과 수정 때마다 서버 시각으로 기록하고 API의 `savedAt`으로 반환한다.
- 서버는 `expense_draft`에 `deleted_at`을 두지 않고 행을 삭제한다. 삭제한 지출 임시저장본은 복구하지 않는다.
- 서버는 고유키를 지출 임시저장본 생성에만 쓰고, 지출 임시저장본을 삭제하면 고유키도 행과 함께 지운다.
- 지출은 정산과 이력이 참조하므로 서버는 [논리 삭제](#지출-삭제)로 지출의 행과 고유키를 남긴다.
- 서버는 정산이 참조하지 않는 지출 임시저장본의 행을 삭제나 탈퇴 때 즉시 물리 삭제한다.
- 그러므로 서버는 [지출 생성 멱등성](#지출-생성-멱등성)과 달리 삭제한 지출 임시저장본의 고유키를 보관하는 별도 저장소를 두지 않는다.
- 1차 MVP는 한 기기 사용을 전제로 한다.
- 응답 유실과 다른 기기의 삭제가 겹치면 늦은 재시도가 새 지출 임시저장본을 만들 수 있다.
- 지출 임시저장본은 여행 합계와 정산에 들어가지 않으므로 서버는 고유키를 따로 보관하는 비용 대신 이 상황을 감수한다.
- 서버는 `expense_draft`에 영수증 이미지와 [영수증 이미지 처리](#영수증-이미지-처리)가 저장하지 않는 결제 정보를 담을 컬럼을 두지 않는다.
- `expense_draft`에는 본인 목록 조회가 저장한 참여자로 지출 임시저장본을 찾도록 `created_by_trip_member_id` 인덱스를 둔다.
- `expense_draft`에는 여행 삭제가 여행으로 지출 임시저장본을 찾도록 `trip_id` 인덱스를 둔다.

### 처리 흐름

다음은 지출 임시저장본 생성 요청의 처리 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: POST /api/v1/trips/{tripId}/expense-drafts
    Server->>Server: 인증, 고유키와 본문 형식 검증
    Server->>DB: BEGIN
    Server->>DB: 회원 행과 trip 행 SELECT FOR SHARE
    Server->>DB: 회원 상태, 여행과 요청자의 참여 확인
    Server->>DB: 고유키로 지출 임시저장본 조회
    alt 기존 지출 임시저장본 없음
        Server->>Server: 여행 확정 확인
        Server->>DB: expense_draft 행 저장
        alt 저장 성공
            Server->>DB: COMMIT
            Server-->>App: 201 Created
        else 고유키 UNIQUE 위반
            Server->>DB: ROLLBACK
            Server->>DB: 새 트랜잭션에서 고유키로 지출 임시저장본 조회
            Server-->>App: 201 Created 또는 409 EXPENSE_IDEMPOTENCY_KEY_REUSED
        end
    else 기존 지출 임시저장본 있음
        Server->>DB: 저장 없이 트랜잭션 종료
        Server-->>App: 201 Created 또는 409 EXPENSE_IDEMPOTENCY_KEY_REUSED
    end
```

- 서버는 잠금을 얻은 뒤 회원 상태, 여행 삭제 여부, 요청자의 참여, 고유키, 여행 확정의 순서로 확인한다.
- 회원 상태, 여행 확정이나 참여 확인에서 조건을 충족하지 못하면 서버는 트랜잭션을 롤백하고 오류를 반환한다.
- 서버는 `name`과 보낸 값 각각의 형식과 범위만 검증하고 [지출 저장](#지출-저장)의 부담액 계산 순서를 실행하지 않는다.
- 서버는 API의 `BY_ITEM`을 `split_type`의 `ITEM`으로 저장한다.
- 서버는 `splitType`을 생략했거나 null로 받으면 `split_type`을 `EQUAL`로 저장한다.
- 서버는 생략했거나 null로 받은 나머지 단일 필드를 NULL로, 배열 필드를 빈 배열로 저장한다.
- 고유키로 찾은 지출 임시저장본을 같은 회원이 같은 여행에 저장했으면 서버는 `201 Created`, `Location`과 그 지출 임시저장본의 현재 저장값을 반환한다.
- 서버는 같은 키의 요청을 같은 임시 저장의 재시도로 보고 처음 요청의 본문과 비교하지 않는다.
- 서버는 지출 임시저장본 생성 고유키를 `expense.idempotency_key`와 대조하지 않는다.
- 삭제한 지출 임시저장본의 고유키로 다시 요청하면 서버는 고유키로 찾은 행이 없으므로 새 지출 임시저장본을 저장한다.
- 지출 임시저장본 수정 요청을 받으면 서버는 새 행을 만들지 않고 같은 행의 모든 입력 컬럼을 요청 값으로 바꾼다.
- 서버는 지출 임시저장본의 목록, 상세, 수정과 삭제에서 `created_by_trip_member_id`가 요청자의 참여자 ID인 행만 다룬다.
- 서버는 `:now`를 앱의 입력이 아니라 서버 시각으로 구한다.

다음 표는 서버가 지출 임시저장본을 삭제하는 계기와 실행 위치다.

| 계기 | 삭제 대상 | 실행 위치 |
| --- | --- | --- |
| 지출 임시저장본 삭제 요청 | 요청한 지출 임시저장본 한 건 | 단독 트랜잭션 |
| `expenseDraftId`를 보낸 지출 생성 요청 | 그 지출 임시저장본 한 건 | 지출을 저장하는 트랜잭션 |
| 여행 나가기 | 나간 회원이 그 여행에 저장한 지출 임시저장본 | 참여자 상태를 `LEFT`로 바꾸는 트랜잭션 |
| 여행 삭제 | 그 여행의 모든 지출 임시저장본 | `trip.deleted_at`을 기록하는 트랜잭션 |
| 회원 탈퇴 | 탈퇴 회원이 저장한 지출 임시저장본과 탈퇴 회원이 관리자인 여행의 모든 지출 임시저장본 | [탈퇴 트랜잭션](user.md#트랜잭션과-동시성) |

- 지출 생성 요청에 `expenseDraftId`가 있으면 서버는 지출을 저장하는 트랜잭션에서 본인 지출 임시저장본 삭제 쿼리를 실행한다. `trip` 행을 잠근 뒤 지출 행을 저장하기 전에 이 쿼리를 실행한다.
- 삭제한 행이 0건이어도 서버는 지출 저장을 계속한다. 다른 기기에서 먼저 삭제한 지출 임시저장본 때문에 지출 저장을 막지 않기 위해서다.
- 같은 고유키로 다시 보낸 지출 생성 요청이면 서버는 삭제 쿼리를 실행하지 않고 처음 만든 지출을 반환한다([지출 생성 멱등성](#지출-생성-멱등성)).
- 서버는 지출 임시저장본을 여행 삭제를 막는 지출 기록으로 세지 않는다([여행 삭제](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/trip.md#여행-삭제)).

다음은 지출 임시저장본의 저장과 삭제를 보여 주는 가상 예시다.

```text
1. 민지가 도쿄 여행에서 지출명 `저녁 식사`만 입력하고 `임시저장`을 누른다.
   결과: 서버는 `expense_draft` 한 행을 저장한다. `split_type`은 `EQUAL`, 나머지 입력 컬럼은 NULL이고 `trip_member_ids`와 `items`는 빈 배열이다. `expense`에는 행을 만들지 않는다.

2. 앱이 1번의 응답을 받지 못해 같은 고유키로 임시 저장을 다시 보낸다.
   결과: 서버는 새 행을 만들지 않고 1번에서 저장한 지출 임시저장본을 `201 Created`로 반환한다.

3. 민지가 그 지출 임시저장본을 불러와 금액과 품목 두 개를 입력하고 다시 `임시저장`을 누른다.
   결과: 서버는 새 행을 만들지 않고 같은 행의 `amount`, `items`와 `updated_at`을 바꾼다.

4. 민지가 나머지 값을 채워 지출 등록을 마치고, 앱은 지출 생성 요청에 그 지출 임시저장본의 ID를 `expenseDraftId`로 보낸다.
   결과: 서버는 한 트랜잭션에서 `expense` 행을 저장하고 `expense_draft` 행을 삭제한다.
```

### 쿼리

다음 쿼리는 지출 임시저장본 생성 트랜잭션에서 요청한 회원의 행을 잠근다.
`:member_id`는 인증한 회원의 ID다.
서버는 이 쿼리를 생성 트랜잭션의 첫 쿼리로 실행하고, 반환한 `status`로 탈퇴 여부를 확인한다.

```sql
-- 지출 임시저장본 생성 전 회원 행 잠금
SELECT id, status
FROM member
WHERE id = :member_id
FOR SHARE;
```

다음 쿼리는 같은 트랜잭션에서 회원 행 다음으로 여행 행을 잠근다.
`:trip_id`는 요청 경로의 `tripId`다.
서버는 반환한 `deleted_at`으로 여행 삭제 여부를 확인하고 요청자의 참여 상태를 조회한 뒤, 반환한 `status`로 여행 확정을 확인한다.

```sql
-- 지출 임시저장본 생성 전 여행 행 잠금
SELECT id, status, deleted_at
FROM trip
WHERE id = :trip_id
FOR SHARE;
```

다음 쿼리는 요청자가 한 여행에 저장한 지출 임시저장본 목록을 조회한다.
`:requester_trip_member_id`는 요청자의 그 여행 참여자 ID다.
서버는 쿼리를 실행하기 전에 여행과 요청자의 참여를 확인하며, 쿼리는 목록 조회 요청의 읽기 트랜잭션에서 실행한다.

```sql
-- 여행의 본인 지출 임시저장본 목록
SELECT d.id, d.trip_id, t.name AS trip_name, d.name, d.amount, d.currency, d.updated_at
FROM expense_draft d
JOIN trip t ON t.id = d.trip_id
WHERE d.trip_id = :trip_id
  AND d.created_by_trip_member_id = :requester_trip_member_id
ORDER BY d.updated_at DESC, d.id DESC
LIMIT :size OFFSET :offset;
```

다음 쿼리는 요청자가 참여 중인 모든 여행의 본인 지출 임시저장본 목록을 조회한다.
`:member_id`는 인증한 회원의 ID이며, 쿼리가 참여자 상태와 여행 삭제 여부를 조건으로 확인한다.
쿼리는 같은 여행의 지출 임시저장본이 이어지도록 여행을 만든 시각과 여행 ID로 먼저 정렬하고, 목록 조회 요청의 읽기 트랜잭션에서 실행한다.

```sql
-- 내 지출 임시저장본 목록
SELECT d.id, d.trip_id, t.name AS trip_name, d.name, d.amount, d.currency, d.updated_at
FROM expense_draft d
JOIN trip_member tm ON tm.id = d.created_by_trip_member_id
JOIN trip t ON t.id = d.trip_id
WHERE tm.member_id = :member_id
  AND tm.status = 'MEMBER'
  AND t.deleted_at IS NULL
ORDER BY t.created_at DESC, d.trip_id DESC, d.updated_at DESC, d.id DESC
LIMIT :size OFFSET :offset;
```

다음 쿼리는 본인 지출 임시저장본의 입력 컬럼 전체를 요청 값으로 바꾼다.
서버는 쿼리를 실행하기 전에 여행과 요청자의 참여를 확인하고, 본인 지출 임시저장본인지는 쿼리의 조건으로 확인한다.
쿼리는 단독 트랜잭션으로 실행한다.

```sql
-- 본인 지출 임시저장본 수정
UPDATE expense_draft
SET name = :name,
    split_type = :split_type,
    currency = :currency,
    paid_date = :paid_date,
    payment_method = :payment_method,
    payer_trip_member_id = :payer_trip_member_id,
    amount = :amount,
    discount_amount = :discount_amount,
    exchange_rate = :exchange_rate,
    exchange_rate_source = :exchange_rate_source,
    exchange_rate_provider = :exchange_rate_provider,
    exchange_rate_base_date = :exchange_rate_base_date,
    trip_member_ids = :trip_member_ids,
    items = :items,
    updated_at = :now
WHERE id = :expense_draft_id
  AND trip_id = :trip_id
  AND created_by_trip_member_id = :requester_trip_member_id
RETURNING id;
```

다음 쿼리는 본인 지출 임시저장본 하나를 삭제한다.
서버는 쿼리를 실행하기 전에 여행과 요청자의 참여를 확인하고, 본인 지출 임시저장본인지는 쿼리의 조건으로 확인한다.
지출 임시저장본 삭제 요청은 이 쿼리를 단독 트랜잭션으로, `expenseDraftId`를 보낸 지출 생성 요청은 지출을 저장하는 트랜잭션에서 실행한다.
지출 생성 요청은 `trip` 행을 잠근 뒤 지출 행을 저장하기 전에 이 쿼리를 실행한다.

```sql
-- 본인 지출 임시저장본 삭제
DELETE FROM expense_draft
WHERE id = :expense_draft_id
  AND trip_id = :trip_id
  AND created_by_trip_member_id = :requester_trip_member_id;
```

다음 쿼리는 나간 회원이 그 여행에 저장한 지출 임시저장본을 삭제한다.
`:member_id`는 나가는 회원의 ID다.
서버는 여행 나가기 트랜잭션에서 `trip` 행을 잠근 뒤 나가는 회원의 참여 정보를 읽기 전에 이 쿼리를 실행한다.
이 쿼리 뒤에 참여 정보를 `FOR NO KEY UPDATE`로 처음 읽는다.
여행에 참여 중인 회원이 아니면 `403`으로 거절하고 이 삭제도 롤백한다.

```sql
-- 나간 회원이 그 여행에 저장한 지출 임시저장본 삭제
DELETE FROM expense_draft
WHERE id IN (
    SELECT d.id
    FROM expense_draft d
    WHERE d.trip_id = :trip_id
      AND d.created_by_trip_member_id IN (
          SELECT tm.id
          FROM trip_member tm
          WHERE tm.trip_id = :trip_id
            AND tm.member_id = :member_id
      )
    ORDER BY d.id
    FOR UPDATE OF d
);
```

다음 쿼리는 삭제하는 여행의 지출 임시저장본을 모두 삭제한다.
`:trip_id`는 삭제하는 여행의 ID다.
서버는 여행 삭제 트랜잭션에서 그 여행의 `trip.deleted_at`을 기록한 뒤에 이 쿼리를 실행한다.
회원 탈퇴는 다음 탈퇴 쿼리 하나로 관리자인 여행의 지출 임시저장본도 함께 삭제한다.

```sql
-- 삭제하는 여행의 모든 지출 임시저장본 삭제
DELETE FROM expense_draft
WHERE id IN (
    SELECT id
    FROM expense_draft
    WHERE trip_id = :trip_id
    ORDER BY id
    FOR UPDATE
);
```

다음 쿼리는 탈퇴 회원이 여러 여행에 저장한 지출 임시저장본과 탈퇴 회원이 관리자인 여행의 모든 지출 임시저장본을 한 번에 삭제한다.
`:member_id`는 탈퇴하는 회원의 ID다.
`:administered_trip_ids`는 탈퇴 회원이 관리자인 여행 ID 목록이다.
관리자인 여행이 없으면 서버는 첫 조건을 뺀다.
서버는 탈퇴 트랜잭션에서 회원 행을 잠그고 관리자인 여행의 `trip.deleted_at`을 기록한 뒤, 참여 정보를 탈퇴로 바꾸기 전에 이 쿼리를 실행한다.

```sql
-- 탈퇴 회원의 지출 임시저장본과 관리자인 여행의 모든 지출 임시저장본 삭제
DELETE FROM expense_draft
WHERE id IN (
    SELECT d.id
    FROM expense_draft d
    WHERE d.trip_id = ANY(:administered_trip_ids)
       OR d.created_by_trip_member_id IN (
           SELECT tm.id
           FROM trip_member tm
           WHERE tm.member_id = :member_id
       )
    ORDER BY d.id
    FOR UPDATE OF d
);
```

### 트랜잭션과 동시성

- 지출 임시저장본 생성 트랜잭션은 회원 행, `trip` 행의 순서로 `SELECT ... FOR SHARE` 잠금을 얻는다.
- 서버는 두 잠금을 얻은 뒤에 회원 상태, 여행 확정과 요청자의 참여 상태를 읽고, 잠금 전에 읽은 값을 쓰지 않는다.
- 회원 행 잠금은 생성을 회원 탈퇴와 차례로 처리하게 한다. 탈퇴 트랜잭션이 회원 행을 `FOR NO KEY UPDATE`로 먼저 잠그기 때문이다.
- `trip` 행 잠금은 생성을 여행 나가기, 여행 삭제, 관리자 탈퇴와 차례로 처리하게 한다. 세 요청이 `trip` 행을 잠그거나 바꾸기 때문이다.
- 여행 나가기는 `trip` 행을 잠근 뒤에 나가는 회원의 지출 임시저장본을 삭제한다.
- 여행 나가기에서 서버는 지출 임시저장본을 삭제한 뒤 참여 정보를 `FOR NO KEY UPDATE`로 읽어 참여 중인지 확인하고 `LEFT`로 바꾼다. 참여 정보를 잠그지 않고 먼저 읽으면 같은 회원의 탈퇴가 커밋한 뒤 나가기가 읽어 둔 값으로 행 전체를 다시 쓴다. 그러면 나가기가 탈퇴 상태와 비운 여행방 닉네임을 되돌린다.
- 여행 삭제는 `trip.deleted_at`을 기록한 뒤에 그 여행의 지출 임시저장본을 삭제한다.
- 회원 탈퇴는 회원 행을 잠그고 관리자인 여행의 `trip.deleted_at`을 기록한 뒤에 지출 임시저장본을 삭제한다.
- 서버는 탈퇴 회원이 저장한 지출 임시저장본과 관리자인 여행의 지출 임시저장본을 한 쿼리로 삭제한 뒤 참여 정보를 바꾼다.
- 여러 지출 임시저장본을 삭제하는 쿼리는 대상 행을 지출 임시저장본 ID 오름차순으로 잠근 뒤 삭제한다. `trip_member`를 하위 쿼리로 읽는 쿼리는 `FOR UPDATE OF d`로 지출 임시저장본 행만 잠근다. 두 범위를 나눠 삭제하면 서로의 여행에 지출 임시저장본을 저장한 두 관리자가 동시에 탈퇴할 때 반대 순서로 잠가 교착이 난다.
- `expenseDraftId`를 보낸 지출 생성은 지출 행을 저장하기 전에 지출 임시저장본을 삭제한다. 지출 행을 먼저 저장하면 외래 키 검사가 기록자의 `trip_member` 행을 잠근 뒤에 지출 임시저장본을 기다린다. 그러면 지출 임시저장본을 먼저 잠그고 참여 정보를 바꾸는 같은 회원의 탈퇴와 교착이 난다.
- 삭제를 잠금이나 `trip` 변경보다 먼저 실행하면 아직 커밋하지 않은 생성 요청의 지출 임시저장본이 삭제되지 않고 남는다.
- 생성이 먼저 커밋되면 뒤에 실행하는 나가기, 삭제나 탈퇴가 그 지출 임시저장본을 삭제한다.
- 나가기, 삭제나 탈퇴가 먼저 커밋되면 서버는 잠금을 얻은 뒤 읽은 상태로 생성을 거절한다.
- `FOR SHARE` 잠금은 서로 충돌하지 않으므로 서버는 같은 여행의 지출 임시저장본 생성 요청을 서로 기다리게 하지 않는다.
- 서버는 고유키를 미리 조회한 결과만으로 같은 키의 동시 요청을 막지 않고 `uq_expense_draft_idempotency_key` 제약으로 막는다.
- 고유키 중복으로 저장에 실패하면 서버는 그 트랜잭션을 롤백하고 새 트랜잭션에서 고유키로 지출 임시저장본을 다시 조회한다.
- 같은 키의 동시 요청 중 늦게 저장하려던 요청에 서버는 재요청과 같은 응답을 보낸다.
- 서버는 지출 임시저장본의 수정과 삭제를 행 잠금 조회 없이 조건부 UPDATE나 DELETE 한 번으로 실행한다.
- 서버는 수정과 삭제의 결과를 영향 행 수로 정한다.
- 같은 지출 임시저장본의 수정 요청이 동시에 오면 서버는 나중에 커밋한 요청의 값을 남긴다.
- 지출 저장이 롤백되면 서버는 같은 트랜잭션에서 실행한 지출 임시저장본 삭제도 롤백한다.
- 서버는 지출 임시저장본 하나로 지출을 한 건만 만들도록 막지 않는다. 같은 저장의 중복 반영은 [지출 생성 멱등성](#지출-생성-멱등성)의 고유키로 막는다.

### 실패 처리

- `Idempotency-Key`가 없거나 UUID 형식이 아니면 서버는 `400`으로 거절한다.
- `name`이 없거나 보낸 값의 형식이나 범위가 맞지 않으면 서버는 지출 임시저장본을 저장하지 않고 `400`으로 거절한다.
- 참여자 ID를 `BIGINT` 범위의 양의 정수로 읽을 수 없으면 서버는 `400`으로 거절한다.
- 정의하지 않은 필드를 받으면 서버는 지출 임시저장본을 저장하지 않고 `400`으로 거절한다.
- 잠금을 얻은 뒤 읽은 회원이 탈퇴했으면 서버는 여행 참여와 같이 `401`로 거절한다.
- 잠금을 얻은 뒤 읽은 여행이 삭제됐으면 서버는 `404`로 거절한다.
- 잠금을 얻은 뒤 읽은 요청자가 참여 중이 아니면 서버는 `403`으로 거절한다.
- 다른 회원이나 다른 여행의 지출 임시저장본에 쓴 고유키이면 서버는 그 지출 임시저장본을 반환하지 않고 `409 EXPENSE_IDEMPOTENCY_KEY_REUSED`로 거절한다.
- 고유키로 찾은 지출 임시저장본이 없고 잠금을 얻은 뒤 읽은 여행이 확정 전이면 서버는 `409 EXPENSE_TRIP_NOT_CONFIRMED`로 거절한다.
- 위반한 제약이 `uq_expense_draft_idempotency_key`일 때만 서버는 고유키 중복으로 판단한다.
- 고유키 중복 뒤 다시 조회했을 때 지출 임시저장본 행이 없으면 서버는 `409 EXPENSE_IDEMPOTENCY_KEY_REUSED`로 거절한다.
- 서버는 잠금을 얻지 않은 재조회 트랜잭션에서 지출 임시저장본을 저장하지 않는다.
- 수정이나 삭제의 영향 행이 0건이면 서버는 `404`로 거절한다.
- 다른 회원의 지출 임시저장본 ID를 받으면 서버는 지출 임시저장본이 있는지 알리지 않고 `404`로 거절한다.
- 지출 생성 요청의 지출 임시저장본 삭제가 0건이면 서버는 오류로 응답하지 않는다.
- 지출 생성 요청이 검증이나 저장에 실패하면 서버는 지출 임시저장본을 삭제하지 않는다.

### 검증

- 지출명만 보낸 생성 요청을 받으면 서버는 `expense_draft` 한 행을 저장하고 `expense`에는 행을 만들지 않는다.
- 지출명이 없거나 공백뿐인 생성 요청을 받으면 서버는 행을 저장하지 않고 `400`을 반환한다.
- `splitType`이 `EQUAL`인데 `items`를 보낸 요청도 서버는 지출 임시저장본으로 저장한다.
- 정수부가 11자리인 금액을 받으면 서버는 행을 저장하지 않고 `400`을 반환한다.
- 원소가 11개인 `tripMemberIds`를 받으면 서버는 행을 저장하지 않고 `400`을 반환한다.
- 확정 전 여행에 생성을 요청하면 서버는 `409 EXPENSE_TRIP_NOT_CONFIRMED`를 반환한다.
- 커밋한 뒤 응답을 받지 못한 생성 요청을 같은 고유키로 다시 보내면 서버는 행을 추가로 저장하지 않는다.
- 같은 고유키의 생성 요청이 동시에 오면 서버는 행을 한 건만 저장한다.
- 다른 회원이 사용한 고유키로 생성을 요청하면 서버는 `409 EXPENSE_IDEMPOTENCY_KEY_REUSED`를 반환한다.
- 지출 임시저장본을 삭제한 뒤 같은 고유키로 생성을 요청하면 서버는 새 행을 저장한다.
- 참여하지 않은 회원이 확정 전 여행에 생성을 요청하면 서버는 `409`가 아닌 `403`을 반환한다.
- 지출 임시저장본을 저장해도 서버는 지출 목록과 참여자의 누적액을 바꾸지 않는다.
- 다른 참여자의 지출 임시저장본 ID로 상세, 수정이나 삭제를 요청하면 서버는 `404`를 반환하고 행을 바꾸지 않는다.
- 관리자가 지출 임시저장본 목록을 요청하면 서버는 관리자 본인이 저장한 지출 임시저장본만 반환한다.
- 지출 임시저장본을 수정하면 서버는 행을 늘리지 않고 같은 행의 `updated_at`을 바꾼다.
- 일부 필드를 생략해 수정하면 서버는 그 컬럼의 기존 값을 NULL이나 빈 배열로 바꾼다.
- `expenseDraftId`를 보낸 지출 생성이 성공하면 서버는 그 지출 임시저장본 행을 삭제한다.
- `expenseDraftId`를 보낸 지출 생성이 금액 검증에 실패하면 서버는 그 지출 임시저장본 행을 남긴다.
- 이미 삭제한 지출 임시저장본의 ID를 `expenseDraftId`로 보내도 서버는 지출을 저장한다.
- 회원이 여행을 나가면 서버는 그 회원의 지출 임시저장본만 삭제하고 다른 참여자의 지출 임시저장본을 남긴다.
- 지출 임시저장본만 있는 여행의 삭제를 요청하면 서버는 여행을 삭제하고 그 여행의 지출 임시저장본 행을 모두 삭제한다.
- 회원이 탈퇴하면 서버는 그 회원이 여러 여행에 저장한 지출 임시저장본 행을 모두 삭제한다.
- 관리자가 탈퇴하면 서버는 그 관리자의 여행에 다른 참여자가 저장한 지출 임시저장본 행도 삭제한다.
- 지출 임시저장본 생성과 여행 나가기가 동시에 오면 서버는 나간 회원의 지출 임시저장본 행을 남기지 않는다.
- 지출 임시저장본 생성과 회원 탈퇴가 동시에 오면 서버는 탈퇴 회원의 지출 임시저장본 행을 남기지 않는다.
- 다른 참여자의 지출 임시저장본 생성과 관리자 탈퇴가 동시에 오면 서버는 삭제한 여행에 지출 임시저장본 행을 남기지 않는다.
- 서버는 내 지출 임시저장본 목록에서 같은 여행의 지출 임시저장본을 이어서 반환하고, 최근에 만든 여행의 지출 임시저장본을 먼저 반환한다.
