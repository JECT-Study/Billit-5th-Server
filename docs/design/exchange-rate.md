# 환율 설계서

## 개요

이 설계서는 개인 환율 기록의 저장, 조회와 삭제, 기준 환율의 매시간 수집과 결제일 기준 조회, 지출을 저장할 때 직접 수정한 환율의 자동 저장과 적용 환율의 보존을 다룬다.
기본 환율을 고르는 조건과 환전 날짜의 입력 기준은 [환율 정책](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/exchange-rate.md)을, 지출의 환율 저장 컬럼은 [지출 설계서](expense.md#저장-데이터)을 따른다.

## 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `manual_exchange_rate.trip_id` | `BIGINT` | NOT NULL, FK `trip.id` | 환율을 기록한 여행 |
| `manual_exchange_rate.created_by_trip_member_id` | `BIGINT` | NOT NULL, FK `trip_member.id` | 환율을 등록한 참여자 |
| `manual_exchange_rate.currency` | `CHAR(3)` | NOT NULL | 환전한 외화의 통화 코드 |
| `manual_exchange_rate.rate` | `DECIMAL(24,12)` | NOT NULL | 외화 1단위의 원화 금액 |
| `manual_exchange_rate.exchange_date` | `DATE` | NOT NULL | 회원이 입력한 환전 당시의 현지 날짜 |
| `manual_exchange_rate.exchange_method` | `exchange_method` | NOT NULL | 환전 수단. `CASH`와 `TRAVEL_CARD` |
| `manual_exchange_rate.created_at` | `TIMESTAMPTZ` | NOT NULL | 등록 시각 |
| `reference_exchange_rate.provider` | `VARCHAR(50)` | NOT NULL | 환율을 고시한 기관의 코드. `ECB`는 유럽중앙은행 |
| `reference_exchange_rate.currency` | `CHAR(3)` | NOT NULL | 외화의 통화 코드 |
| `reference_exchange_rate.base_date` | `DATE` | NOT NULL | 고시 기관이 환율을 고시한 기준일 |
| `reference_exchange_rate.rate` | `DECIMAL(24,12)` | NOT NULL | 고시 기관이 제공한 외화 1단위의 원화 금액 |
| `reference_exchange_rate.created_at` | `TIMESTAMPTZ` | NOT NULL | 행을 저장한 시각 |

- 서버는 환전 시각, 시간대, 현재 위치와 국가코드를 저장하지 않는다.
- `manual_exchange_rate`에는 `uq_manual_exchange_rate_record` 제약 `UNIQUE (trip_id, created_by_trip_member_id, currency, exchange_date, exchange_method, rate)`를 둔다.
- 서버는 `manual_exchange_rate`의 행을 저장한 뒤 수정하지 않고 삭제만 한다. 삭제한 행은 복구하지 않는다. 이유: [ADR exchange-rate-delete-only](../adr/2026-11-28-exchange-rate-delete-only.md)
- 지출은 적용 환율을 값으로 복사하므로 `manual_exchange_rate`를 참조하지 않는다.
- `reference_exchange_rate`에는 `uq_reference_exchange_rate_provider_currency_base_date` 제약 `UNIQUE (provider, currency, base_date)`를 둔다.
- `reference_exchange_rate`는 고시 기관이 환율을 고시한 날짜마다 한 행을 둔다. 주말과 휴일처럼 고시가 없는 날짜의 행은 없다.
- 서버는 `reference_exchange_rate`의 행을 저장한 뒤 갱신하거나 삭제하지 않는다. 과거 고시 환율은 바뀌지 않는다.

## 처리 흐름

### 개인 환율 등록

- 서버는 요청자의 여행 참여 정보에서 `created_by_trip_member_id`를 정한다.
- 같은 기록의 중복 등록은 `uq_manual_exchange_rate_record` 제약으로 막는다. 이유: [ADR exchange-rate-duplicate-409](../adr/2026-11-28-exchange-rate-duplicate-409.md)

### 개인 환율 삭제

- 서버는 요청자의 여행 참여 정보에서 `created_by_trip_member_id`를 정한다.
- 서버는 기록 ID, 여행과 `created_by_trip_member_id`가 모두 같은 행을 삭제한다.
- 삭제한 행이 없으면 서버는 `404 COMMON_NOT_FOUND`를 반환한다.

### 결제일 기준 환율 조회

다음은 결제일 기준 환율 조회의 처리 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: GET /api/v1/reference-exchange-rates
    Server->>Server: 인증과 요청 형식 검증
    Server->>DB: 고시 기관, 통화와 결제일로 기준 환율 조회
    alt 결제일 이전 7일 안의 행
        Server-->>App: 200 저장한 환율
    else 7일 안의 행 없음
        Server-->>App: 404 EXCHANGE_RATE_NOT_PUBLISHED
    end
```

- 서버는 고시 기관 API를 호출하지 않고 `reference_exchange_rate`의 `ECB` 행만 조회한다.
- 서버는 회원이 입력한 현지 결제 날짜 `paidDate`를 조회 날짜로 쓴다.
- 서버는 UTC+14의 현재 날짜보다 뒤인 `paidDate`를 `400 COMMON_INVALID_REQUEST`로 거절한다. 이유: [ADR exchange-rate-future-date-utc14](../adr/2026-11-28-exchange-rate-future-date-utc14.md)
- 서버는 `base_date`가 `paidDate`보다 늦지 않고 `paidDate`의 7일 전보다 이르지 않은 행 중 `base_date`의 역순으로 첫 행을 결제일의 환율로 쓴다. 이유: [ADR exchange-rate-lookback-7days](../adr/2026-11-28-exchange-rate-lookback-7days.md)
- 서버는 응답의 `baseDate`에 행의 `base_date`를 담는다. `paidDate`가 고시가 없는 날짜면 `baseDate`는 `paidDate`보다 이르다.
- 서버는 응답의 `rate`를 저장한 환율의 소수점 셋째 자리에서 `HALF_UP`으로 반올림한다.
- 최종 부담액을 계산하는 환율의 통화는 지출의 결제 통화와 같다.

### 기준 환율 수집

다음은 기준 환율 수집의 처리 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant Server as 서버
    participant Provider as 고시 기관 API
    participant DB as DB

    loop 4개 통화
        Server->>Provider: 서버 날짜의 환율 요청
        alt 고시값 수신
            Server->>DB: 기준일의 기준 환율 저장
        else 고시값 없음
            Server->>Server: 저장 생략
        else 장애나 타임아웃
            Server->>Server: 수집 실패 로그와 수집 중단
        end
    end
```

- 서버는 매시 정각(`Asia/Seoul`)에 수집을 시작한다. [ECB 기준 환율 안내](https://www.ecb.europa.eu/stats/policy_and_exchange_rates/euro_reference_exchange_rates/html/index.en.html)는 영업일 16:00 CET 무렵에 환율을 고시한다고 밝힌다.
- 서버는 Frankfurter API로 `ECB` 고시 환율을 조회한다. 서버는 `JPY`, `USD`, `EUR`, `CNY`를 기준 통화로, `KRW`를 대상 통화로 요청한다.
- 서버는 서버 날짜(`Asia/Seoul`)를 조회 날짜로 요청한다. 고시 기관은 조회 날짜에 고시가 없으면 그 이전에 고시한 가장 최근 환율과 그 기준일을 반환한다.
- 서버는 고시 기관이 반환한 기준일을 `base_date`로 저장한다. 서버는 조회 날짜를 저장하지 않는다.
- 서버는 반환한 기준일의 행이 이미 있으면 저장하지 않는다.
- 서버는 고시 기관이 환율을 반환하지 않으면 그 통화의 행을 저장하지 않는다.
- 서버는 고시 기관이 제공한 환율을 반올림하지 않고 저장한다.
- 서버는 고시 기관 API를 호출하는 동안 DB 트랜잭션을 열어 두지 않는다.
- 서버는 서비스를 시작하기 전에 운영 DB에 직전 6개월의 고시 기준일마다 4개 통화의 행을 저장한다.

### 지출의 적용 환율

- 지출에 적용한 환율의 저장은 [지출 설계서](expense.md#지출-저장)를 따른다.
- 개인 환율 기록을 삭제해도 서버는 기존 지출과 정산의 환율을 바꾸지 않는다.

### 직접 수정한 환율의 자동 저장

- 서버는 지출을 생성하거나 수정할 때 다음 조건을 모두 만족하면 적용 환율을 개인 환율 기록으로 자동 저장한다.
  - 결제 수단 `expense.payment_method`가 `CASH`나 `TRAVEL_CARD`다.
  - 결제자 `expense.payer_trip_member_id`가 요청자 본인이다.
  - 결제 통화가 `KRW`가 아니다.
  - `exchangeRateSource`가 `MANUAL`이다.
- 서버는 지출을 수정할 때 요청의 `exchangeRate`가 수정 전 `expense.exchange_rate`와 같으면 자동 저장하지 않는다.
- 서버는 `created_by_trip_member_id`를 요청자의 여행 참여 정보에서 정하고, `exchange_date`에 `paidDate`를, `exchange_method`에 `expense.payment_method`를 저장한다. 이유: [ADR exchange-rate-autosave-from-expense](../adr/2026-11-30-exchange-rate-autosave-from-expense.md)
- 서버는 같은 여행에서 요청자가 결제 통화로 등록한 개인 환율 기록 중 `exchange_date`가 `paidDate`와 같은 기록이 있으면 그 기록 중 등록 시각이 가장 늦은 기록의 `rate`를, 없으면 전체 기록 중 등록 시각이 가장 늦은 기록의 `rate`를 지출의 환율과 비교한다.
- 비교한 `rate`가 지출의 환율과 같으면 서버는 자동 저장하지 않는다. 이유: [ADR exchange-rate-autosave-compare-default](../adr/2026-11-30-exchange-rate-autosave-compare-default.md)
- 서버는 `exchangeRateSource`가 `MANUAL`이면 개인 기록을 그대로 쓴 환율과 회원이 직접 입력한 환율을 구분하지 않고 같은 기준을 적용한다.
- 서버는 자동 저장을 지출 저장과 같은 트랜잭션에서 실행하고 커밋에 성공한 뒤에 성공 응답을 보낸다.
- 서버는 자동 저장 여부를 지출 저장 응답에 담지 않는다.
- 서버는 같은 멱등성 키의 재요청에서 지출을 다시 저장하지 않으므로 자동 저장도 다시 실행하지 않는다.

## 쿼리

`:requester_trip_member_id`는 인증된 요청자의 여행 참여 정보에서 구한다.
`:payment_currency`는 회원이 지출에 선택한 결제 통화이고, `:paid_date`는 지출의 결제일이다.
기본 환율을 고르는 쿼리는 등록 시각인 `created_at`을 정렬 기준으로 쓰고, 같으면 `id`로 정렬한다.
이 쿼리에서 `exchange_date`는 `:paid_date`와 같은 기록을 앞에 두는 데만 쓰고, 그 밖의 순서에는 영향을 주지 않는다.
[FX-01 내 환율 목록](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/api-spec/exchange-rate.md#fx-01-내-환율-목록)은 `exchange_date`, `created_at`, `id`의 역순으로 정렬해 기록을 페이지 단위로 반환하고, `exchangeDate`를 받으면 `exchange_date`가 같은 기록만 반환한다.
[FX-01 내 환율 목록](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/api-spec/exchange-rate.md#fx-01-내-환율-목록)의 처리 규칙에 따라 앱이 고르는 기록은 다음 쿼리의 결과와 같다. 이유: [ADR exchange-rate-default-by-paid-date](../adr/2026-11-30-exchange-rate-default-by-paid-date.md)

다음 쿼리는 요청자가 같은 여행에서 결제 통화로 등록한 개인 환율 기록 중 기본 환율이 되는 기록 하나를 조회한다.
`exchange_date`가 `:paid_date`와 같은 기록이 있으면 그 기록 중 등록 시각이 가장 늦은 기록을, 없으면 전체 기록 중 등록 시각이 가장 늦은 기록을 반환한다.

```sql
-- 결제일 기준 기본 환율의 개인 환율 기록
SELECT id, currency, rate, exchange_date, exchange_method, created_at
FROM manual_exchange_rate
WHERE trip_id = :trip_id
  AND created_by_trip_member_id = :requester_trip_member_id
  AND currency = :payment_currency
ORDER BY (exchange_date = :paid_date) DESC, created_at DESC, id DESC
LIMIT 1;
```

다음은 개인 환율 기록 3개로 쿼리 결과를 보여 주는 가상 예시다.

```text
기록 A: USD, 환전 날짜 2026-11-28, 10:00 등록
기록 B: USD, 환전 날짜 2026-11-29, 11:00 등록
기록 C: JPY, 환전 날짜 2026-11-29, 12:00 등록

1. 회원이 결제일 2026-11-28인 본인 현금 지출의 결제 통화로 USD를 고른다.
   결과: 기록 A를 적용한다. 결제일과 환전 날짜가 같은 기록은 A뿐이며, 등록 시각이 더 늦은 B는 환전 날짜가 다르다.

2. 회원이 결제일 2026-11-30인 본인 현금 지출의 결제 통화로 USD를 고른다.
   결과: 기록 B를 적용한다. 같은 날짜의 기록이 없으므로 등록 시각이 가장 늦은 기록을 쓴다.

3. 회원이 결제일 2026-11-30인 지출의 결제 통화를 JPY로 바꾼다.
   결과: 기록 C를 적용한다.

4. 회원이 기록 B를 삭제한 뒤 결제일 2026-11-30인 지출의 결제 통화로 USD를 고른다.
   결과: 기록 A를 적용한다.

5. 회원이 결제일 2026-11-30인 지출의 결제 통화를 EUR로 바꾼다.
   결과: 쿼리는 행을 반환하지 않는다. 기본 환율은 결제일 기준 API 환율이다.
```

다음 쿼리는 지출의 환율을 개인 환율 기록으로 자동 저장한다.
`:currency`, `:rate`, `:paid_date`와 `:payment_method`는 지출의 결제 통화, 적용 환율, 결제일과 결제 수단이다.
요청자가 같은 여행에서 결제 통화로 등록한 기록 중 `exchange_date`가 `:paid_date`와 같은 기록이 있으면 그 기록 중, 없으면 전체 기록 중 등록 시각이 가장 늦은 기록의 `rate`가 `:rate`와 같으면 쿼리는 행을 저장하지 않는다.
같은 기록이 이미 있어도 쿼리는 행을 저장하지 않는다. 이유: [ADR exchange-rate-autosave-compare-default](../adr/2026-11-30-exchange-rate-autosave-compare-default.md), [ADR exchange-rate-default-by-paid-date](../adr/2026-11-30-exchange-rate-default-by-paid-date.md)
쿼리는 지출을 저장하는 트랜잭션 안에서 실행한다.

```sql
-- 직접 수정한 환율의 자동 저장
INSERT INTO manual_exchange_rate (trip_id, created_by_trip_member_id, currency, rate, exchange_date, exchange_method, created_at)
SELECT :trip_id, :requester_trip_member_id, :currency, :rate, :paid_date, :payment_method, :now
WHERE (
    SELECT rate
    FROM manual_exchange_rate
    WHERE trip_id = :trip_id
      AND created_by_trip_member_id = :requester_trip_member_id
      AND currency = :currency
    ORDER BY (exchange_date = :paid_date) DESC, created_at DESC, id DESC
    LIMIT 1
) IS DISTINCT FROM :rate
ON CONFLICT ON CONSTRAINT uq_manual_exchange_rate_record DO NOTHING;
```

다음은 USD 개인 환율 기록으로 기록 A(9.50, 환전 날짜 2026-11-28, 현금, 10:00 등록)와 기록 B(9.30, 환전 날짜 2026-11-29, 현금, 11:00 등록)가 있는 가상 예시다.

```text
1. 회원이 결제일 2026-11-30인 본인 현금 지출의 환율을 9.50으로 직접 입력해 저장한다.
   결과: 결제일 2026-11-30의 기록이 없으므로 비교 대상은 전체에서 등록 시각이 가장 늦은 기록 B다. B의 환율이 9.30이므로 서버는 9.50 기록을 새로 저장한다. 결제일 2026-11-30의 다음 기본 환율은 9.50이다.

2. 회원이 결제일 2026-11-30인 다음 본인 현금 지출을 기본 환율 9.50 그대로 저장한다.
   결과: 결제일 2026-11-30의 기록 중 등록 시각이 가장 늦은 기록의 환율이 9.50이므로 서버는 기록을 저장하지 않는다. 지출은 정상 저장한다.

3. 회원이 본인 현금 지출의 환율을 1번과 같은 9.50으로 직접 입력하되 결제일을 2026-12-01로 바꿔 저장한다.
   결과: 결제일 2026-12-01의 기록이 없으므로 비교 대상은 전체에서 등록 시각이 가장 늦은 기록이다. 그 환율이 9.50이므로 서버는 기록을 저장하지 않는다.
```

다음은 기록 A와 B에서 결제일 2026-11-28인 지출의 환율을 기록 B와 같은 9.30으로 저장하는 가상 예시다.

```text
1. 회원이 결제일 2026-11-28인 본인 현금 지출의 환율을 9.30으로 직접 입력해 저장한다.
   결과: 전체에서 등록 시각이 가장 늦은 기록 B의 환율이 9.30이지만 비교 대상은 같은 결제일의 기록 A다. A의 환율이 9.50이므로 서버는 9.30 기록을 저장한다. 결제일 2026-11-28의 다음 기본 환율은 9.30이다.
```

다음은 기록 A와 B에 기록 A2(9.40, 환전 날짜 2026-11-28, 현금, 10:30 등록)를 더한 가상 예시다.

```text
1. 회원이 결제일 2026-11-28인 본인 현금 지출의 환율을 9.50으로 직접 입력해 저장한다.
   결과: 같은 결제일의 비교 대상 A2의 환율이 9.40이지만 기록 A와 환전 날짜, 환전 수단과 환율이 같으므로 서버는 기록을 저장하지 않는다. 지출은 정상 저장하고, 결제일 2026-11-28의 기본 환율은 A2의 9.40으로 유지한다.
```

다음 쿼리는 요청자가 본인이 등록한 개인 환율 기록 하나를 삭제한다.
`:exchange_rate_id`는 요청 경로의 `exchangeRateId`다.
삭제 조건이 본인 기록인지 확인하며, 쿼리는 단독 트랜잭션으로 실행한다.

```sql
-- 본인이 등록한 개인 환율 기록 삭제
DELETE FROM manual_exchange_rate
WHERE id = :exchange_rate_id
  AND trip_id = :trip_id
  AND created_by_trip_member_id = :requester_trip_member_id;
```

다음 쿼리는 결제일의 기준 환율을 조회한다.
`:provider`는 `ECB`이고, `:currency`와 `:paid_date`는 요청의 `currency`와 `paidDate`다.
쿼리는 `base_date`가 결제일 이전 7일 안인 행 중 `base_date`가 가장 늦은 행 하나를 반환하고, 그런 행이 없으면 행을 반환하지 않는다.
쿼리는 트랜잭션 없이 실행한다.

```sql
-- 결제일의 기준 환율
SELECT provider, currency, base_date, rate
FROM reference_exchange_rate
WHERE provider = :provider
  AND currency = :currency
  AND base_date <= :paid_date
  AND base_date >= :paid_date - 7
ORDER BY base_date DESC
LIMIT 1;
```

다음 쿼리는 고시 기관에서 받은 환율을 저장한다.
`:base_date`는 고시 기관이 반환한 기준일이다.
같은 행이 이미 있으면 쿼리는 행을 저장하지 않는다.
쿼리는 단독 트랜잭션으로 실행한다.

```sql
-- 기준 환율 저장
INSERT INTO reference_exchange_rate (provider, currency, base_date, rate, created_at)
VALUES (:provider, :currency, :base_date, :rate, :now)
ON CONFLICT (provider, currency, base_date) DO NOTHING;
```

다음은 결제일의 고시값이 없거나 아직 고시되지 않은 상황의 가상 예시다.
2026-12-05(토)과 2026-12-06(일)에는 고시가 없다. 고시 기관은 평일 16:00 CET 무렵에 그날의 환율을 고시하며, 이 시각은 서버 날짜로 다음 날 00:00 무렵이다.
`reference_exchange_rate`에 저장한 JPY 행의 `base_date`는 2026-12-03과 2026-12-04뿐이다.

```text
1. 서버 날짜 2026-12-07(월) 10:00에 회원이 결제일 2026-12-04(금)의 JPY 환율을 조회한다.
   결과: 서버는 base_date 2026-12-04 행을 반환하고 응답의 baseDate는 2026-12-04다.

2. 같은 시각에 회원이 결제일 2026-12-05(토)의 JPY 환율을 조회한다.
   결과: 결제일 이전 7일 안에서 base_date가 가장 늦은 행이 2026-12-04이므로 서버는 그 행을 반환하고 응답의 baseDate는 2026-12-04다.

3. 같은 시각에 회원이 결제일 2026-12-06(일)의 JPY 환율을 조회한다.
   결과: 서버는 base_date 2026-12-04 행을 반환하고 응답의 baseDate는 2026-12-04다.

4. 같은 시각에 회원이 결제일 2026-12-07(월)의 JPY 환율을 조회한다.
   결과: 2026-12-07의 환율이 아직 고시되지 않았으므로 서버는 base_date 2026-12-04 행을 반환하고 응답의 baseDate는 2026-12-04다. 서버는 고시 기관 API를 호출하지 않는다.

5. 서버 날짜 2026-12-08(화) 01:00의 수집에서 서버가 JPY 환율을 서버 날짜 2026-12-08로 요청한다.
   결과: 고시 기관이 기준일 2026-12-07의 환율을 주므로 서버는 base_date 2026-12-07 행을 저장한다. 서버는 2026-12-08 행을 저장하지 않는다.

6. 같은 시각에 회원이 결제일 2026-12-07(월)의 JPY 환율을 다시 조회한다.
   결과: 서버는 base_date 2026-12-07 행을 반환하고 응답의 baseDate는 2026-12-07이다.

7. 같은 시각에 회원이 결제일 2026-12-06(일)의 JPY 환율을 다시 조회한다.
   결과: base_date 2026-12-07 행은 결제일보다 늦으므로 서버는 base_date 2026-12-04 행을 반환한다.

8. 서버 날짜 2026-12-08(화) 02:00의 수집에서 서버가 JPY 환율을 서버 날짜 2026-12-08로 다시 요청한다.
   결과: 고시 기관이 기준일 2026-12-07의 환율을 주지만 같은 행이 이미 있으므로 서버는 행을 저장하지 않는다.
```

## 트랜잭션과 동시성

- 같은 여행에서 본인이 같은 기록의 등록을 동시에 요청하면 서버는 `uq_manual_exchange_rate_record` 제약으로 한 건만 저장한다.
- 같은 기록의 삭제를 동시에 요청하면 서버는 한 요청만 행을 삭제하고 나머지 요청을 `404 COMMON_NOT_FOUND`로 거절한다.
- 본인의 같은 환율로 지출을 동시에 저장하면 서버는 자동 저장의 비교 대상 기록 확인을 동시에 통과한 요청마다 기록을 저장할 수 있다. 이 기록의 환율이 같으므로 기본 환율은 바뀌지 않는다.
- 자동 저장하려는 기록이 `uq_manual_exchange_rate_record` 제약과 충돌하면 서버는 `ON CONFLICT DO NOTHING`으로 기록을 저장하지 않고 지출 저장을 계속한다.
- 서버 인스턴스 여러 개가 같은 시각에 수집하면 각 인스턴스는 고시 기관 API를 호출할 수 있다.
- 같은 고시 기관, 통화와 기준일의 행을 동시에 저장하면 서버는 `ON CONFLICT DO NOTHING`으로 한 행만 저장한다.
- 수집의 저장 쿼리가 영향 행 0건이면 서버는 다른 실행이 이미 저장했다고 보고 오류로 처리하지 않는다.

## 실패 처리

- 결제 통화의 개인 환율 기록이 없으면 조회 쿼리는 다른 통화의 기록을 반환하지 않는다.
- 개인 환율 등록이 `uq_manual_exchange_rate_record` 제약을 위반하면 서버는 `409 EXCHANGE_RATE_DUPLICATED`를 반환한다.
- 삭제 조건에 맞는 행이 없으면 서버는 `404 COMMON_NOT_FOUND`를 반환한다. 기록이 없거나, 이미 삭제했거나, 다른 회원이 등록한 기록이면 같다.
- 결제일 이전 7일 안의 기준 환율 행이 없으면 서버는 `404 EXCHANGE_RATE_NOT_PUBLISHED`를 반환한다.
- 자동 저장 쿼리가 SQL 오류로 실패하면 서버는 지출 저장을 롤백하고 오류를 반환한다.
- API 환율 조회에 실패하면 서버는 임의 환율을 반환하지 않는다.
- 수집 중 고시 기관이 장애나 타임아웃으로 응답하지 않으면 서버는 그 실행의 남은 통화 수집을 중단한다.
- 수집이 실패하면 서버는 실패한 통화와 원인을 로그로 남긴다.
- 수집이 실패해도 서버는 이미 저장한 통화의 행을 유지하고, 다음 실행에서 4개 통화를 다시 요청한다.
- 수집이 실패해도 서버는 결제일 기준 환율 조회에서 고시 기관 API를 호출하지 않는다.

## 검증

- 같은 여행에 결제 통화와 다른 통화의 기록만 있으면 조회 쿼리는 행을 반환하지 않는다.
- 같은 여행의 다른 참여자만 결제 통화의 기록을 등록했으면 조회 쿼리는 행을 반환하지 않는다.
- 결제 통화의 기록이 여러 개이고 `exchange_date`가 `paid_date`와 같은 기록이 없으면 조회 쿼리는 `created_at`이 가장 늦은 기록을 반환한다.
- `exchange_date`가 `paid_date`와 같은 기록이 있으면 조회 쿼리는 다른 `exchange_date`의 기록이 더 늦게 등록됐어도 같은 날짜 기록 중 `created_at`이 가장 늦은 기록을 반환한다.
- `exchange_date`가 같은 기록이 `exchange_method`만 다르면 조회 쿼리는 `exchange_method`와 관계없이 `created_at`이 가장 늦은 기록을 반환한다.
- FX-01을 `exchangeDate`로 조회하면 서버는 `exchange_date`가 같은 기록만 반환하고, 같은 기록이 없으면 빈 배열을 반환한다.
- FX-01은 늦게 등록한 기록이라도 `exchange_date`가 이르면 뒤에 반환한다.
- FX-01의 `exchangeDate`가 빈 값이면 서버는 생략한 것으로 보고 모든 환전 날짜의 기록을 반환한다.
- 기본 환율이 되는 기록을 삭제하면 조회 쿼리는 남은 기록 중 같은 결제일의 기록에서, 같은 결제일의 기록이 없으면 전체 기록에서 `created_at`이 가장 늦은 기록을 반환한다.
- `exchange_date`가 `paid_date`와 같은 기록끼리, 또는 그런 기록이 없을 때의 기록끼리 `created_at`이 같으면 조회 쿼리는 `id`가 큰 기록을 반환한다.
- 개인 환율 기록을 삭제해도 서버는 기존 지출의 `exchange_rate`를 바꾸지 않는다.
- 같은 여행에서 본인이 통화, 환전 날짜, 환전 수단과 환율이 같은 기록을 동시에 두 번 등록하면 서버는 한 건만 저장하고 다른 요청을 `409`로 거절한다.
- 환전 날짜만 다른 기록을 등록하면 서버는 별개 기록으로 저장한다.
- 본인이 등록한 기록을 삭제하면 서버는 `204`를 반환하고 행을 지운다.
- 다른 회원이 등록한 기록의 삭제를 요청하면 서버는 행을 지우지 않고 `404`를 반환한다.
- 이미 삭제한 기록의 삭제를 다시 요청하면 서버는 `404`를 반환한다.
- `currency`가 `KRW`이면 서버는 `400`으로 거절한다.
- `currency`가 `KRW`이면 서버는 기준 환율 조회 쿼리를 실행하지 않는다.
- `paidDate`가 UTC+14의 현재 날짜와 같으면 서버는 환율을 조회한다.
- `paidDate`가 UTC+14의 현재 날짜보다 뒤이면 서버는 `400`으로 거절하고 기준 환율 조회 쿼리를 실행하지 않는다.
- 기준 환율을 조회하면 서버는 행이 없어도 고시 기관 API를 호출하지 않는다.
- `base_date`가 `paidDate`와 같은 행이 있으면 서버는 그 행을 반환한다.
- `base_date`가 `paidDate`보다 이르고 7일 전 이후인 행만 있으면 서버는 `base_date`가 가장 늦은 행을 반환하고 응답의 `baseDate`는 그 행의 `base_date`다.
- `base_date`가 `paidDate`의 7일 전인 행만 있으면 서버는 그 행을 반환한다.
- `base_date`가 `paidDate`의 8일 전인 행만 있으면 서버는 `404`를 반환한다.
- `base_date`가 `paidDate`보다 늦은 행만 있으면 서버는 `404`를 반환한다.
- `reference_exchange_rate`에 저장한 환율이 `9.0909`이면 서버는 응답의 `rate`를 `9.09`로 반환한다.
- 수집에서 고시 기관이 기준일 2026-12-04의 환율을 반환하면 서버는 `base_date`가 2026-12-04인 행을 저장한다.
- 수집에서 서버 날짜와 다른 기준일을 받아도 서버는 서버 날짜의 행을 저장하지 않는다.
- 수집에서 기준일의 행이 이미 있으면 서버는 행을 갱신하지 않는다.
- 수집에서 고시 기관이 환율을 반환하지 않으면 서버는 행을 저장하지 않는다.
- 고시 기관이 `9.0909`를 반환하면 서버는 `9.0909`를 저장한다.
- 고시 기관 API가 수집 중 타임아웃되면 서버는 실패 로그를 남기고 남은 통화를 수집하지 않는다.
- 타임아웃으로 실패한 다음 실행에서 서버는 4개 통화를 고시 기관 API로 다시 요청한다.
- 서버 인스턴스 2개가 같은 시각에 수집해도 서버는 같은 기준일의 행을 한 행만 저장한다.
- 본인 현금 지출을 `MANUAL` 환율로 저장하면 서버는 `exchange_date`가 `paidDate`이고 `exchange_method`가 `CASH`인 개인 환율 기록을 지출과 같은 트랜잭션에서 저장한다.
- 본인 트래블 카드 지출을 `MANUAL` 환율로 저장하면 서버는 `exchange_method`가 `TRAVEL_CARD`인 개인 환율 기록을 저장한다.
- 같은 결제일의 기록이 있고 그중 등록 시각이 가장 늦은 기록과 환율이 같으면 서버는 개인 환율 기록을 저장하지 않고 지출은 저장한다.
- 같은 결제일의 기록이 없고 전체에서 등록 시각이 가장 늦은 기록과 환율이 같으면 서버는 개인 환율 기록을 저장하지 않고 지출은 저장한다.
- 같은 결제일의 기록이 있고 그중 등록 시각이 가장 늦은 기록과 환율이 다르면 서버는 전체에서 등록 시각이 가장 늦은 기록과 환율이 같아도 개인 환율 기록을 저장한다.
- 같은 결제일의 기록이 없고 전체에서 등록 시각이 가장 늦은 기록과 환율이 다르면 서버는 개인 환율 기록을 저장한다.
- `exchange_date`가 `paidDate`와 같은 기록 중 가장 최근 기록이 아닌 기록과 환전 수단과 환율이 같으면 서버는 개인 환율 기록을 저장하지 않는다.
- 일반 카드 지출, 타인이 결제한 지출, 원화 지출이나 `AUTO` 환율 지출을 저장하면 서버는 개인 환율 기록을 저장하지 않는다.
- 지출을 수정할 때 `exchangeRate`가 수정 전 환율과 같으면 서버는 개인 환율 기록을 저장하지 않는다.
- 자동 저장이 SQL 오류로 실패하면 서버는 지출, 품목과 부담액도 저장하지 않는다.
- 같은 멱등성 키로 지출 생성을 다시 요청하면 서버는 개인 환율 기록을 다시 저장하지 않는다.
