# 운영 환경과 개인정보 보호

이 문서는 서버 구성, 백업과 로그 정리 작업, 접근 권한, 유출 사고 대응과 서버 설정을 다룬다.
개인정보의 수집 항목, 보관 기간, 처리 위탁과 파기는 [개인정보 정책서](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/privacy.md)를 따른다.
이 문서의 내용은 서버 저장소의 `docs/`로 옮길 대상이다.

마지막 확인: 2026-11-25, 서버 저장소 구현 기준. 운영 서버와 개발 서버의 설정은 2026-11-16 기준이고, 접근 권한, 취급자 접속 기록과 영수증 인식 경로의 서버 설정은 2026-11-26 기준.

## 서버 구성

서버와 파일 저장소는 모두 Oracle Cloud Infrastructure(OCI) 춘천 리전(`ap-chuncheon-1`)에 있다. 서울 리전이 아니다.

| 데이터 | 저장 위치 |
| --- | --- |
| 회원, 여행, 지출, 지출 임시저장본, 로그인 세션 | 운영 데이터 서버의 PostgreSQL |
| 운영 DB 백업 | OCI Object Storage 비공개 버킷 |
| 서버 로그 | 개발과 모니터링 서버의 Loki |
| 로그인 기록 | 운영 데이터 서버의 PostgreSQL |
| 서버 지표(CPU, 메모리) | 개발과 모니터링 서버의 Prometheus, 14일 보관 |
| 취급자 접속 기록 | OCI Object Storage 비공개 버킷 |

운영 데이터 서버는 공인 IP가 없는 사설 서브넷에 있다. PostgreSQL(5432)과 Redis(6379)는 운영 앱 서버에서 오는 연결만 허용한다.

데이터별 보관 기간은 [개인정보 정책서의 저장 위치와 보관 기간](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/privacy.md#저장-위치와-보관-기간)을 따른다.

## 백업과 로그 정리

운영 DB는 매시 5분에 전체 백업해 OCI Object Storage 비공개 버킷에 올린다. 7일이 지난 백업은 지우되, 최근 성공한 백업 7개는 남긴다. 매주 일요일 05:20(KST)에 백업을 네트워크가 끊긴 별도 DB에 복원해 복구되는지 시험한다.

DB가 망가지면 최대 1시간치 데이터를 잃고 1시간 안에 다시 켜는 것을 목표로 한다. 운영 데이터 서버를 잃으면 4시간 안에 다시 켜는 것을 목표로 한다. 복구 절차와 훈련 기록은 [Infra 저장소의 백업과 복구](https://github.com/JECT-Study/Billit-5th-Infra/blob/main/infra/BACKUP.md)에서 관리한다.

복원하면 백업 뒤에 탈퇴한 회원의 정보가 되살아난다. 복구 도구가 해당 회원 ID를 출력하며, 그 회원을 다시 탈퇴 처리한 뒤 서비스를 켠다. 보관 기간이 지나 지웠던 로그인 기록, 알림, 동의 기록 등은 다음 예약 정리(매일 03:00~03:55 KST)가 다시 지운다.

3개월이 지난 로그인 기록은 서버 스케줄러가 매일 03:30(KST)에 지운다.

운영 서버 2대는 매일 00:30(KST)에 전날의 취급자 접속 기록을 OCI Object Storage 비공개 버킷에 올린다.
접속 기록에는 서버 SSH 로그인과 `sudo` 명령, 운영 DB의 접속과 종료, 사람 계정이 실행한 SQL이 들어간다.
서비스 전용 계정이 실행한 SQL은 넣지 않는다.
서버는 이 버킷에 파일을 만들 수만 있고, 지난 파일을 읽거나 지우거나 덮어쓰지 못한다.
365일이 지난 파일은 버킷의 수명 주기 규칙이 지운다.

## 전송 구간 암호화와 접근 권한

- 앱과 서버 사이의 HTTPS는 `billit.kr` 도메인의 인증서를 쓴다.
- 서버에 사람이 접속할 때는 사설 네트워크(Tailscale)를 거쳐 SSH 키로만 로그인한다. 비밀번호 로그인은 막혀 있다.
- 운영 서버 2대의 접속 계정은 개인정보 취급자인 BE 3명에게만 있다. 개발 서버에는 FE도 접속한다.
- 사람이 운영 DB를 볼 때는 사람마다 만든 읽기 전용 계정을 쓰고, 쓰기가 필요한 관리 작업만 관리자 계정으로 한다. 두 계정이 실행한 SQL은 취급자 접속 기록에 남는다.
- 배포는 배포 전용 계정이 허용된 배포 명령만 실행할 수 있다.
- DB와 Redis는 서비스 전용 계정과 비밀번호로 접근하며, 비밀번호는 서버의 환경 파일에만 둔다.

## 유출 사고 때 바로 할 수 있는 차단 조치

| 조치 | 효과 |
| --- | --- |
| JWT 서명 키(`JWT_SECRET`) 교체 후 재배포 | 발급한 모든 Access Token, Refresh Token과 가입 전용 토큰이 무효가 된다. 모든 회원이 다시 로그인한다 |
| 로그인 세션 일괄 종료(`auth_session.revoked_at` 일괄 기록) | 서명 키를 바꾸지 않고 기존 세션만 끊는다 |
| DB, Redis, 외부 API 키 교체 | 유출된 비밀값으로 접근하지 못하게 한다 |
| 서버 접속 계정, SSH 키와 Tailscale 기기 제거 | 사람의 서버 접근을 회수한다 |
| 운영 DB 사람 계정 잠금 | 사람의 운영 DB 접근을 회수한다 |
| 이전 이미지로 롤백 | 배포 도구로 직전 정상 버전으로 되돌린다 |

유출 규모는 DB에서 영향받은 회원 수와 항목을 SQL로 바로 셀 수 있다.

1차 기술 대응(원인 파악, 접근 차단, 로그 보존)은 BE 담당자 3명이 1차, 2차, 3차 순서로 맡는다. 담당자의 연락처는 이 문서에 적지 않고 유출 대응 매뉴얼에서 관리한다. 예방 점검은 출시 전 1회 하고, 이후 분기마다 1회 한다.

클라우드 사업자에게 보안 사고 지원을 요청할 때는 OCI 콘솔의 도움말(?)에서 Create a Support request를 선택하고 Service Request로 접수한다. 전화는 오라클 한국 고객지원(+82 1588-8501)으로 한다.

회원에게 알리는 방법은 [개인정보 정책서의 보호 조치와 유출 통지](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/privacy.md#보호-조치와-유출-통지)를 따른다.

## 서버 설정

| 환경 변수 | 사용하는 곳 |
| --- | --- |
| `JWT_SECRET` | Billit 토큰 서명. 64바이트 이상의 값을 base64로 인코딩해 넣는다. |
| `GOOGLE_CLIENT_ID` | Google ID 토큰의 발급 대상 검증 |
| `KAKAO_NATIVE_APP_KEY` | Kakao ID 토큰의 발급 대상 검증 |
| `APPLE_TEAM_ID`, `APPLE_KEY_ID`, `APPLE_CLIENT_ID`, `APPLE_PRIVATE_KEY_BASE64` | Apple ID 토큰 검증과 인가 코드 교환 |
| `AUTH_TOKEN_ENCRYPTION_KEY` | Apple Refresh Token 암호화 |

개발 서버와 운영 서버에 값을 등록했다. 값은 저장소에 기록하지 않는다.

API 문서 경로(`/swagger-ui.html`, `/api-docs/**`, `/scalar/**`)는 개발 서버에서 게이트웨이의 별도 인증으로 보호하고, 운영 서버에서는 게이트웨이가 막는다.

`JWT_SECRET`은 개발 서버와 운영 서버에 서로 다른 값을 쓰며, 값이 없으면 서버가 시작되지 않는다. `GOOGLE_CLIENT_ID`는 개발 서버에 개발용, 운영 서버에 출시용 웹 클라이언트 ID를 쓴다.

## 외부 호출의 시간 제한과 장애 격리 기준

제공처마다 정상 응답 시간이 다르므로 호출 종류별로 연결 대기와 응답 대기의 제한을 구분한다. 이유: [ADR external-call-timeouts-by-type](../adr/2026-12-05-external-call-timeouts-by-type.md)
제공처별 지연·실패율과 같은 시점의 서버 요청 스레드 점유를 함께 본다.
다른 API까지 느려지면 동시 호출 제한을, 특정 제공처의 실패가 계속되면 해당 제공처의 호출 일시 차단을 검토한다.
영수증 인식 경로의 동시 요청 한도는 Nginx의 503 응답 비율과 Nginx·JVM 메모리 여유를 함께 보고 판단한다.

## 영수증 인식 경로의 서버 설정

영수증 이미지의 처리 기준은 [지출 설계서의 영수증 이미지 처리](../design/expense.md#영수증-이미지-처리)를, 수탁자와 국외 이전은 [개인정보 정책서의 처리 위탁과 국외 이전](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/privacy.md#처리-위탁과-국외-이전)을 따른다.

영수증 이미지가 디스크 임시 파일을 거치지 않도록 영수증 인식 경로에 다음 설정을 둔다.

| 위치 | 설정 |
| --- | --- |
| Nginx | 영수증 인식 경로(`/api/v1/trips/{tripId}/receipt-recognitions`)만 요청 본문 한도(`client_max_body_size`)와 `client_body_buffer_size`를 서버의 multipart 요청 한도와 같은 16MB로 둔다. 운영은 진입점 Nginx에, 개발은 진입점 Nginx와 개발 게이트웨이 Nginx 두 곳에 둔다. |
| Nginx | Nginx 컨테이너의 메모리 한도(128MB)를 넘지 않도록 이 경로는 서버마다 동시에 4개까지 받는다. 넘으면 Nginx가 `503 EXPENSE_RECOGNITION_UNAVAILABLE`을 앱 오류와 같은 형식으로 응답한다. |
| Spring | multipart의 `file-size-threshold`를 16MB로 두어 업로드 파일을 메모리로 받는다. 이미지는 15MB, 요청 전체는 16MB까지 받는다. |

Nginx 설정은 Infra 저장소에, Spring 설정은 서버 저장소의 환경별 설정 파일에 있다.

이미지가 디스크를 거치지 않는지는 다음 두 가지로 확인한다. Spring과 Nginx 모두 요청이 끝나면 임시 파일을 지우므로, 요청이 끝난 뒤 임시 디렉터리가 비어 있는지만 봐서는 확인할 수 없다.

- 서버 테스트는 실제 이미지를 업로드하고, 요청을 처리하는 도중에 Tomcat 임시 디렉터리에 업로드 파일이 생기지 않는지 검사한다.
- dev 배포 후 영수증 이미지를 업로드하고, 진입점 Nginx와 개발 게이트웨이 Nginx의 error log에 `a client request body is buffered to a temporary file` 경고가 없는지 Grafana에서 확인한다.
