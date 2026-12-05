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
| `TIMEOUT` | 연결 또는 응답 시간 초과 |
| `HTTP_ERROR` | 외부 API의 HTTP 오류. 404도 빈 목록으로 바꾸지 않습니다. |
| `INVALID_RESPONSE` | 본문 없음, 파싱 실패, 필수값 누락, 양수가 아닌 환율, 요청과 다른 통화, 요청일 이후 데이터, 중복 대상 통화 또는 같은 통화의 환율이 1이 아닌 응답 |

## 지표

Micrometer 지표를 Prometheus로 노출합니다. 외부 호출 시간과 결과, 저장한 행의 hit와 miss를 보고 timeout과 제공처 이중화가 필요한지 판단합니다.

| 지표 | 종류 | 태그 | 기록 시점 |
| --- | --- | --- | --- |
| `exchange.rate.provider.fetch` | Timer | `provider`, `result` | 외부 제공처를 호출할 때마다 호출 시간과 결과를 기록합니다. |
| `exchange.rate.reference.lookup` | Counter | `provider`, `result` | 결제일 기준 환율 조회에서 저장한 행을 찾으면 `hit`, 못 찾으면 `miss`를 기록합니다. |

- Timer에는 사용자 요청과 일일 수집의 호출이 함께 기록됩니다. 일일 수집은 하루 한 번 최대 56회를 호출하며 실패는 수집 로그로 확인합니다.
- `result`는 `SUCCESS`와 [실패 계약](#실패-계약)의 reason(`CONNECTION`, `TIMEOUT`, `HTTP_ERROR`, `INVALID_RESPONSE`)입니다. 제공처가 빈 목록을 반환해도 호출은 `SUCCESS`입니다.
- Timer는 백분위 히스토그램(10ms~10s)을 노출하므로 Prometheus에서 `exchange_rate_provider_fetch_seconds_bucket`으로 p95, p99를 계산합니다.
- 사용자에게 간 환율 `503`은 `http.server.requests`의 `uri="/api/v1/reference-exchange-rates"`, `status="503"`으로 확인합니다.
- `miss`는 사용자 요청이 일으킨 외부 호출의 상한입니다. 저장한 행이 없는 날짜의 조회만 외부를 호출하며, 호출이 실패해도 `miss`로 기록합니다. 일일 수집의 호출은 `miss`에 포함되지 않습니다.

### 외부 호출 구조를 다시 검토할 기준

Tomcat 스레드 풀(최대 200개) 사용이 70~80%를 넘고 같은 시간에 `TIMEOUT` 비율이 함께 오르면, circuit breaker와 외부 동시 호출 수 제한을 검토합니다. 스레드 풀은 모든 API가 함께 쓰므로 다른 요청이 많을수록 적은 `miss`로도 기준에 닿습니다.

스레드는 `jvm_threads_live_threads`로 봅니다. 가상 스레드를 쓰지 않아 Tomcat 스레드는 OS 스레드와 일대일이지만, 이 지표는 Tomcat 밖의 스레드와 유휴 Tomcat 스레드도 포함합니다. 로컬 부하 테스트에서는 정상일 때 79개, Tomcat 스레드 125개가 사용 중일 때 180개, 풀이 포화됐을 때 252~269개였고, 부하가 끝난 직후에도 줄지 않았습니다. 70~80%는 약 190~230개에 해당하므로 200개를 시작값으로 두고 운영의 평소 값을 확인해 조정합니다. 부하가 풀렸는지는 이 지표로 판단하지 않습니다.

`TIMEOUT` 비율은 다음 식으로 계산합니다.

```promql
sum(rate(exchange_rate_provider_fetch_seconds_count{result="TIMEOUT"}[5m]))
  / sum(rate(exchange_rate_provider_fetch_seconds_count[5m]))
```

외부 API 계약은 [Frankfurter 공식 문서](https://frankfurter.dev/)와 [v2 OpenAPI](https://api.frankfurter.dev/v2/openapi.json)를 참고합니다.
