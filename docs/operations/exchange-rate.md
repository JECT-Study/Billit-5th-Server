# 환율 연동

## 조회 계약

[ExchangeRateClient](../../src/main/kotlin/com/ject/external/exchangerate/ExchangeRateClient.kt)의 `fetch(base, quotes, date)`로 단일 날짜를 조회합니다. Frankfurter 구현은 `/v2/providers/{source}/rates`에 기준 통화, 대상 통화 목록과 날짜를 전달합니다.

- 기준 통화와 대상 통화는 ISO 4217 대문자 코드입니다. 대상 통화 목록은 비어 있을 수 없습니다.
- `date`는 주입받은 `Clock`의 `Asia/Seoul` 기준 오늘 이하여야 합니다. 잘못된 입력은 외부 호출 전에 `IllegalArgumentException`으로 거절합니다.
- `rate`는 기준 통화 1단위당 대상 통화의 양입니다. 같은 통화의 환율은 1입니다.
- 결과의 `date`는 실제 데이터 기준일입니다. 휴일이나 발표 전에는 요청일보다 이전일 수 있으며 통화별로 다를 수 있습니다.
- 결과는 날짜, 대상 통화 오름차순입니다. 정상적인 빈 목록과 일부 통화 누락은 그대로 반환합니다.
- `source`는 설정된 환율 제공 기관입니다. 초기값은 ECB입니다. 설정 방법은 [환경 설정](configuration.md#환율-외부-연동)을 따릅니다.

## 정밀도와 업무 경계

외부 응답의 환율은 `BigDecimal`로 받고 추가 반올림하지 않습니다. 선택한 기준 통화로 직접 조회하며 EUR 원본을 이용한 별도 교차 계산은 수행하지 않습니다.

원화 환산과 반올림은 업무에서 [API 공통 규칙](../contributing/api-conventions.md#금액과-환율)을 적용합니다. 누락된 통화, 서로 다른 기준일과 오래된 데이터의 사용 여부도 업무에서 판단합니다. 외부 연동은 저장과 적용일 선택을 수행하지 않습니다.

## 실패 계약

외부 조회 실패는 `ExchangeRateException`으로 전달합니다. 원인 예외와 HTTP 상태 코드를 보존하며 자동 재시도하지 않습니다.

| reason | 의미 |
| --- | --- |
| `CONNECTION` | 연결 실패 등 네트워크 오류 |
| `CONNECT_TIMEOUT` | 연결 대기 시간 초과. TCP 연결과 HTTPS 연결 준비를 포함합니다. |
| `READ_TIMEOUT` | 응답 대기 시간 초과. 응답 대기는 연결 시간을 포함해 세므로 연결 중에 응답 대기가 먼저 끝나도 이 이유입니다. |
| `HTTP_ERROR` | 외부 API의 HTTP 오류. 404도 빈 목록으로 바꾸지 않습니다. |
| `INVALID_RESPONSE` | 본문 없음, 파싱 실패, 필수값 누락, 양수가 아닌 환율, 요청과 다른 통화, 요청일 이후 데이터, 중복 대상 통화 또는 같은 통화의 환율이 1이 아닌 응답 |

## 지표

Micrometer 지표를 Prometheus로 노출합니다. 외부 호출 시간과 결과, 저장한 행의 hit와 miss로 수집 상태와 조회 결과를 확인합니다.

| 지표 | 종류 | 태그 | 기록 시점 |
| --- | --- | --- | --- |
| `exchange.rate.provider.fetch` | Timer | `provider`, `result` | 외부 제공처를 호출할 때마다 호출 시간과 결과를 기록합니다. |
| `exchange.rate.reference.lookup` | Counter | `provider`, `result` | 결제일 기준 환율 조회에서 저장한 행을 찾으면 `hit`, 못 찾으면 `miss`를 기록합니다. 조회는 고시 기관을 호출하지 않습니다. |

- Timer에는 매시간 수집의 호출만 기록됩니다. 수집은 한 번에 통화 4개를 조회하며 실패는 [수집 로그](#수집-로그)로 확인합니다.
- `result`는 `SUCCESS`와 [실패 계약](#실패-계약)의 reason(`CONNECTION`, `CONNECT_TIMEOUT`, `READ_TIMEOUT`, `HTTP_ERROR`, `INVALID_RESPONSE`)입니다. 호출 실패 로그(`exchange_rate_unavailable`)의 `reason`에도 같은 이름이 남습니다. 제공처가 빈 목록을 반환해도 호출은 `SUCCESS`입니다.
- Timer는 백분위 히스토그램(10ms~10s)을 노출하므로 Prometheus에서 `exchange_rate_provider_fetch_seconds_bucket`으로 p95, p99를 계산합니다.
- `miss`는 저장한 행이 없어 `404`로 응답한 조회입니다. `miss`가 늘면 수집이 멈췄거나 적재 기간보다 이른 결제일을 조회한 것입니다.

## 수집 로그

기준 환율 수집은 매시 정각에 통화 4개의 최근 환율을 조회해 고시 기준일의 행으로 저장합니다. 수집이 멈췄는지는 다음 로그로 확인합니다.

| 로그 `event` | 의미 |
| --- | --- |
| `reference_rate_collection_failed` | 고시 기관의 장애나 타임아웃으로 그 실행의 남은 통화를 수집하지 않았습니다. |
| `reference_rate_collection_incomplete` | 고시 기관이 그 통화의 고시값을 반환하지 않았습니다. |

`reference_rate_collection_failed`가 연속으로 오래 이어지면 결제일 기준 환율 조회가 오래된 환율을 반환하거나 `404`를 반환합니다. 이 로그의 알림은 infra팀이 설정합니다.

## 초기 적재

서비스를 시작하기 전에 운영 DB에 직전 6개월의 기준 환율을 적재합니다. 수집은 최근 값만 저장하므로 적재하지 않은 과거 결제일은 `404`가 됩니다. [scripts/backfill-reference-rates.sh](../../scripts/backfill-reference-rates.sh)가 Frankfurter에서 기간의 환율을 받아 `INSERT` 문으로 출력합니다. 같은 기준일의 행이 있으면 저장하지 않으므로 다시 실행해도 됩니다.

```sh
scripts/backfill-reference-rates.sh 6 | psql "$DATABASE_URL"
```

외부 API 계약은 [Frankfurter 공식 문서](https://frankfurter.dev/)와 [v2 OpenAPI](https://api.frankfurter.dev/v2/openapi.json)를 참고합니다.
