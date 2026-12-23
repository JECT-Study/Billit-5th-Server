# 용어집

서버의 문서, 주석, 오류 메시지와 테스트 이름에서 사용하는 기술 용어입니다. 영문은 개념이나 기존 코드와의 대응을 나타내며, 새 Entity나 API 필드를 정의하지 않습니다.

참여자, 여행, 지출, 환율과 정산의 업무 용어는 문서 저장소의 [용어집](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/glossary/glossary.md)을 따릅니다.

## 인증

| 용어 | 영어 | 의미 |
| --- | --- | --- |
| 로그인 | Login | 사용자가 서비스에 접속하기 위해 인증을 진행하는 과정입니다. |
| 인증 | Authentication | 요청한 사용자가 누구인지 확인하는 절차입니다. |
| 권한 확인 | Authorization | 사용자가 요청한 작업을 수행할 수 있는지 확인하는 절차입니다. |
| 세션 | Session | 로그인 상태를 식별하고 유지하기 위한 정보입니다. |
| 액세스 토큰 | Access token | API 요청에 인증 정보를 전달하는 토큰입니다. |

## 회원

| 용어 | 영어 | 의미 |
| --- | --- | --- |
| 회원 | Member | 서비스에 가입한 사람입니다. 여행 참여자와 구분합니다. |
| 계정 | Account | 회원의 로그인과 서비스 이용을 위해 관리하는 정보입니다. |
| 프로필 | Profile | 서비스에 표시하는 회원 정보입니다. |
| 프로필 이미지 | Profile image | 회원의 프로필에 표시하는 이미지입니다. |

## 환율 조회

| 용어 | 영어 | 의미 |
| --- | --- | --- |
| 통화 | Currency, `currency` | 금액을 표시하는 화폐 단위입니다. 국가와 구분합니다. |
| 통화 코드 | Currency code | KRW, USD, JPY처럼 통화를 식별하는 ISO 4217 코드입니다. |
| 환율 | Exchange rate, `rate` | 기준 통화 1단위를 다른 통화로 환산할 때의 비율입니다. |
| 기준 통화 | Base currency, `base` | 환율에서 1단위로 놓는 통화입니다. 여행의 기본 통화와 구분합니다. |
| 환산할 통화 | Quote currency, `quote`, `quotes` | 기준 통화를 바꿀 통화입니다. EUR에서 KRW로 환산한다면 KRW입니다. `quotes`는 여러 통화를 받습니다. |
| 조회 날짜 | 요청의 `date` | 환율을 조회할 때 기준으로 지정하는 날짜입니다. |
| 환율 기준일 | 응답의 `date` | 반환된 환율 데이터의 실제 기준 날짜입니다. 조회 날짜와 다를 수 있습니다. |
| 환율 제공 기관 | Provider, `source` | 환율을 산출하고 발표하는 기관입니다. 초기 설정은 유럽중앙은행인 ECB입니다. |
| 환율 API 서비스 | Frankfurter | 환율 제공 기관의 데이터를 API로 전달하는 서비스입니다. 환율 제공 기관과 구분합니다. |
| 원화 환율 | KRW per unit | 외화 1단위당 원화 금액입니다. |
| 교차 환율 | Cross rate | 공통 기준 통화의 환율을 이용해 계산한 두 통화 사이의 환율입니다. |

`quote`는 한국어 문장에서 “환산할 통화”로 씁니다. 외부 API의 필드 이름은 그대로 유지합니다. 조회와 실패 처리는 [환율 연동](operations/exchange-rate.md)을 따릅니다.

## 오브젝트 스토리지

| 용어 | 영어 | 의미 |
| --- | --- | --- |
| 오브젝트 스토리지 | Object storage | 이미지와 영수증 등 파일을 객체 단위로 보관하는 외부 저장소입니다. |
| 객체 | Object | 오브젝트 스토리지에 보관하는 파일과 그 메타데이터입니다. |
| 버킷 | Bucket | 객체를 담는 저장 공간입니다. |
| 객체 키 | Object key, `key` | 버킷 안에서 객체를 식별하는 값입니다. |
| Presigned URL | Presigned URL | 지정한 작업을 정해진 시간 동안 허용하는 서명이 포함된 URL입니다. |
| 업로드 URL | `createUploadUrl` | 클라이언트가 객체를 업로드하도록 발급하는 Presigned URL입니다. |
| 다운로드 URL | `createDownloadUrl` | 클라이언트가 객체를 다운로드하도록 발급하는 Presigned URL입니다. |
| 유효 기간 | `expiresIn` | URL을 사용할 수 있는 시간의 길이입니다. |
| 만료 시각 | `expiresAt` | URL의 유효 기간이 끝나는 시점입니다. |
| 메타데이터 | Object metadata | 객체의 크기, Content-Type과 ETag 같은 부가 정보입니다. |

저장소 사용과 실패 처리는 [오브젝트 스토리지 가이드](operations/storage.md)를 따릅니다.

## 비동기 이벤트 처리

| 용어 | 영어 | 의미 |
| --- | --- | --- |
| 비동기 이벤트 처리 | Asynchronous event processing | 이벤트를 발행한 작업과 별도의 스레드에서 후속 작업을 처리하는 방식입니다. |
| 이벤트 처리 스레드 풀 | `eventExecutor` | 비동기 이벤트 처리에 사용하는 스레드들을 관리합니다. |
| 작업 큐 | Work queue, `queueCapacity` | 스레드가 사용 중일 때 처리할 작업을 보관하는 공간입니다. `queueCapacity`는 보관할 수 있는 작업 수입니다. |

설정과 작업 거절 처리는 [비동기 이벤트 처리](operations/configuration.md#비동기-이벤트-처리)를 따릅니다.
