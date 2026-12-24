# 여행 설계서

## 개요

이 설계서는 여행과 여행 참여자의 저장 구조, 참여 인원이 바뀌는 요청의 잠금과 여행 생성 멱등성을 다룬다.
업무 규칙은 [여행 정책서](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/trip.md)를 따른다.

## 여행과 참여자

서버는 참여자마다 `trip_member` 행 하나를 두고, 여행 확정과 인원이 바뀌는 요청을 `trip` 행 잠금으로 차례로 처리한다.

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `trip.country_code` | `VARCHAR(3)` | NOT NULL | 대표 국가 코드. 기타 국가이면 `ETC` |
| `trip.custom_country_name` | `VARCHAR(10)` | NULL | 직접 입력한 기타 국가명. NULL이면 `country_code`가 `ETC`가 아님 |
| `trip.member_capacity` | `INTEGER` | NOT NULL | 관리자를 포함한 총인원 |
| `trip.status` | `trip_status` | NOT NULL | 여행 확정 상태. `UNCONFIRMED`(확정 전)와 `CONFIRMED`(확정 후) |
| `trip.confirmed_at` | `TIMESTAMPTZ` | NULL | 여행 확정 시각. NULL이면 확정 전 |
| `trip_member.member_id` | `BIGINT` | NULL, FK `member.id` | 로그인 참여자의 회원. NULL이면 비로그인 참여자 |
| `trip_member.trip_nickname` | `VARCHAR(10)` | NULL | 로그인 참여자와 비로그인 참여자의 여행방 닉네임. NULL이면 탈퇴 회원 |
| `trip_member.role` | `trip_member_role` | NOT NULL | 여행별 역할. `ADMIN`(관리자)과 `MEMBER` |
| `trip_member.status` | `trip_member_status` | NOT NULL | 참여자 상태. `MEMBER`(로그인 참여자), `GUEST`(비로그인 참여자), `LEFT`(나간 회원), `WITHDRAWN`(탈퇴 회원) |
| `trip_member.left_at` | `TIMESTAMPTZ` | NULL | 여행을 나간 시각. NULL이면 나간 적이 없거나 다시 참여함 |

- `trip`에는 `CHECK ((country_code = 'ETC') = (custom_country_name IS NOT NULL))` 제약을 둔다.
- `trip_member`에는 `UNIQUE (trip_id, trip_nickname)` 제약과 `UNIQUE (trip_id, member_id)` 제약을 둔다.
- `trip`에는 관리자를 가리키는 컬럼을 두지 않는다.
- 서버는 `role = ADMIN`인 `trip_member` 행으로 관리자를 판단한다. 이유: [ADR trip-admin-by-member-role](../adr/2026-11-22-trip-admin-by-member-role.md)
- 다른 업무 영역은 참여자를 `member.id`가 아닌 `trip_member.id`로 참조한다.

### 처리 흐름

다음은 여행 확정과 인원이 바뀌는 요청의 처리 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: 여행 확정 또는 인원 변경 요청
    Server->>DB: BEGIN
    Server->>DB: trip 행 SELECT FOR NO KEY UPDATE
    Server->>DB: 확정 상태와 등록된 참여자 수 조회
    alt 변경 조건 충족
        Server->>DB: trip 또는 trip_member 변경
        Server->>DB: COMMIT
        Server-->>App: 성공 응답
    else 변경 조건 미충족
        Server->>DB: ROLLBACK
        Server-->>App: 오류 응답 또는 확정 전 상태
    end
```

- 인원이 바뀌는 요청은 여행 참여, 여행 나가기, 비로그인 참여자 등록과 삭제, 총인원 변경이다.
- 로그인 참여자가 참여하거나 관리자가 비로그인 참여자를 등록하면 서버는 `trip_member` 행을 만든다.
- 등록 인원은 참여자 행을 직접 센다.
- 조회 병목이 측정되고 인덱스 조정으로 해결되지 않을 때만 별도 인원 컬럼을 검토한다. 이유: [ADR trip-count-participants-by-rows](../adr/2026-12-05-trip-count-participants-by-rows.md)
- 서버는 빈자리 행을 미리 만들지 않는다. 빈자리 수는 `trip.member_capacity`에서 등록된 참여자 수를 뺀 값이다([총인원과 빈자리](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/trip.md#총인원과-빈자리)).
- 총인원을 바꾸면 서버는 `trip_member` 행을 만들거나 지우지 않는다.
- 빈자리가 남아 여행 확정 조건을 충족하지 못하면 서버는 여행을 바꾸지 않고 `200 OK`와 `UNCONFIRMED`를 반환한다([여행 확정(`confirmTrip`)](../../src/main/resources/api-docs/domains/trip.yml)).
- 회원이 여행에 참여하면 서버는 `member_id`가 있는지 보고 참여자 상태를 정한다.
- 회원이 여행을 나가면 서버는 행을 지우지 않고 참여자 상태를 `LEFT`로 바꾼다.
- 회원이 여행을 나가면 서버는 `left_at`에 나간 시각을 기록한다.
- 서버는 나간 회원의 행을 지출과 정산에서 계속 참조하므로 `deleted_at`으로 조회에서 제외하지 않는다.
- 나간 회원이 확정 전에 다시 참여하면 서버는 새 행을 만들지 않고 기존 행을 다시 쓴다([재참여](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/trip.md#재참여)).
- 서버는 나간 회원의 `trip_nickname`을 바꾸지 않고, 여행 상세를 조회할 때 여행방 닉네임 대신 `나간 회원 N`을 반환한다.
- `나간 회원 N`의 번호는 같은 여행에서 `left_at`이 빠른 순서로 1부터 붙이고, 시각이 같으면 여행 참여자 ID 순이다.
- 서버는 `나간 회원 N`의 번호를 `탈퇴한 사용자 N`의 번호([유저 설계서](user.md#처리-흐름))와 따로 센다.
- 나간 회원이 탈퇴해도 서버는 `left_at`을 지우지 않고 그 회원을 나간 순서에 계속 세므로, 뒤에 나간 회원의 번호는 바뀌지 않는다.
- 나간 회원이 다시 참여하면 서버는 `left_at`을 NULL로 비우고 나가기 전에 쓰던 여행방 닉네임을 다시 반환하며, 뒤에 나간 회원의 번호는 하나씩 당겨진다.
- 서버는 조회하는 회원과 관계없이 같은 나간 회원에게 같은 `나간 회원 N`을 반환한다.
- 관리자가 비로그인 참여자를 삭제하면 서버는 그 행을 지운다.
- 대표 국가가 기타 국가이면 서버는 `country_code`에 `ETC`를, 입력한 국가명을 `custom_country_name`에 저장한다.
- 회원이 여행에 처음 참여하면 서버는 계정 닉네임(`member.nickname`)과 별개로 입력한 여행방 닉네임을 `trip_nickname`에 저장한다.
- 여행 상세를 조회하면 서버는 `trip_member.status`가 `MEMBER`이고 `member.profile_image_key`가 NULL이 아닌 참여자에게만 이미지 URL을 만든다.
- 서버는 [프로필 이미지](user.md#프로필-이미지)와 같은 1시간 읽기 서명으로 참여자의 이미지 URL을 만든다.

같은 여행의 참여자 행 21에 여행방 닉네임 `민수`가 있다고 가정한다.
다음은 여행방 닉네임 제약의 가상 예시다.

```text
1. 관리자가 비로그인 참여자를 `민수`로 등록하거나 다른 비로그인 참여자의 이름을 `민수`로 수정한다.
   결과: 서버는 요청을 거절한다.

2. 회원이 여행방 닉네임 `민수`로 참여한다.
   결과: 서버는 요청을 거절한다.

3. 계정 닉네임이 `민수`인 회원이 여행방 닉네임 `민지`로 참여한다.
   결과: 서버는 `trip_nickname`에 `민지`를 저장한다.
```

### 트랜잭션과 동시성

- 여행 확정이나 인원이 바뀌는 요청이 오면 서버는 같은 트랜잭션에서 `trip` 행을 `SELECT ... FOR NO KEY UPDATE`로 먼저 잠근다. 이유: [ADR trip-lock-row-for-headcount-changes](../adr/2026-11-22-trip-lock-row-for-headcount-changes.md)
- 서버는 `trip` 행을 잠근 뒤에 확정 상태와 등록된 참여자 수를 확인한다.
- 여행 나가기는 `trip` 행을 잠근 뒤에 지출 임시저장본을 삭제하고 나가는 회원의 참여 정보를 `FOR NO KEY UPDATE`로 읽는다. 여행 삭제는 `trip.deleted_at`을 기록한 뒤에 지출 임시저장본을 삭제한다([지출 임시저장본](expense.md#지출-임시저장본)).
- 서버는 `trip` 행 잠금을 기다리는 시간에 `lock_timeout` 상한을 둔다.
- 개발 환경에서 여행 확정의 잠금 대기 상한 2초를 시험하고 정상 요청이 중단되는지 확인한 뒤 운영 상한을 정한다. 이유: [ADR trip-confirm-lock-timeout](../adr/2026-12-11-trip-confirm-lock-timeout.md)
- 같은 여행방 닉네임의 저장 요청이 동시에 오면 서버는 `UNIQUE (trip_id, trip_nickname)` 제약으로 한 건만 저장한다.

### 실패 처리

- 잠금 대기가 `lock_timeout`을 넘으면 서버는 재시도하지 않고 오류를 반환한다. 응답은 [여행 확정(`confirmTrip`)](../../src/main/resources/api-docs/domains/trip.yml)을 따른다.
- 같은 여행에 이미 있는 여행방 닉네임으로 등록하거나 수정하면 서버는 요청을 거절한다.
- 같은 회원이 같은 여행에 다시 참여하면 서버는 `UNIQUE (trip_id, member_id)` 제약으로 두 번째 행을 저장하지 않는다.
- 등록된 참여자 수가 총인원과 같으면 서버는 신규 참여와 비로그인 참여자 등록을 거절한다.
- 이미 참여 중인 회원이 다시 참여를 요청하면 서버는 정원과 관계없이 기존 참여 정보를 반환한다([여행 참여(`joinTripByInviteCode`)](../../src/main/resources/api-docs/domains/trip.yml)).
- 여행 상세에서 Object Storage를 쓸 수 없는 환경이거나 참여자의 읽기 서명에 실패하면 서버는 URL을 만들지 못한 참여자의 `profileImageUrl`만 null로 반환한다.
- 참여자의 이미지 URL을 만들지 못해도 서버는 여행 상세를 `200 OK`로 반환한다.
- 참여자의 이미지 URL을 만들지 못하면 서버는 경고 로그를 남긴다.

### 검증

- 참여 중인 로그인 참여자가 프로필 이미지를 등록했으면 서버는 여행 상세에서 그 참여자의 `profileImageUrl`로 1시간 동안 유효한 이미지 URL을 반환한다.
- 나간 회원이 프로필 이미지를 등록했어도 서버는 여행 상세에서 그 회원의 `profileImageUrl`을 null로 반환한다.
- 나간 회원이 있는 여행 상세를 조회하면 서버는 그 회원의 `tripNickname`을 먼저 나간 순서대로 `나간 회원 1`, `나간 회원 2`로 반환한다.
- 먼저 나간 회원이 탈퇴한 뒤 여행 상세를 조회하면 서버는 뒤에 나간 회원의 번호를 바꾸지 않고 반환한다.
- 나간 회원이 다시 참여한 뒤 여행 상세를 조회하면 서버는 그 회원의 `tripNickname`으로 나가기 전에 쓰던 여행방 닉네임을 반환한다.
- Object Storage를 쓸 수 없는 환경에서 여행 상세를 조회하면 서버는 이미지를 등록한 참여자의 `profileImageUrl`을 null로 반환한다.
- 여행 상세에서 참여자 한 명의 읽기 서명에 실패하면 서버는 그 참여자의 `profileImageUrl`만 null로 반환한다.
- Object Storage를 쓸 수 없거나 참여자의 읽기 서명에 실패해도 서버는 `200 OK`로 여행 상세를 반환한다.

## 여행 생성 멱등성

앱은 여행 생성 요청의 `Idempotency-Key` 헤더에 UUID 형식의 고유키를 보내고, 서버는 같은 회원이 같은 키로 다시 보낸 요청에 처음 만든 여행을 반환한다.

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `trip.idempotency_key` | `UUID` | NOT NULL, UNIQUE `uq_trip_idempotency_key` | 앱이 만든 여행 생성 고유키 |

- 서버는 고유키를 여행 생성에만 쓴다.
- 서버는 키 하나로 여행 하나만 만든다.
- 서버는 고유키를 만료 없이 여행과 함께 보관한다.
- 서버는 키를 사용한 회원을 그 키로 만든 여행의 `role = ADMIN`인 `trip_member.member_id`로 확인한다. 이유: [ADR trip-admin-by-member-role](../adr/2026-11-22-trip-admin-by-member-role.md)

### 처리 흐름

다음은 여행 생성 요청의 처리 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: POST /api/v1/trips
    Server->>Server: 인증과 본문 검증
    Server->>DB: 고유키로 여행 조회
    alt 기존 여행 없음
        Server->>DB: 여행, 관리자 참여 정보와 고유키 저장
        alt 저장 성공
            Server-->>App: 201 Created
        else 고유키 UNIQUE 위반
            Server->>DB: 새 트랜잭션에서 고유키로 여행 조회
            Server-->>App: 201 Created 또는 409 TRIP_IDEMPOTENCY_KEY_REUSED
        end
    else 기존 여행 있음
        Server-->>App: 201 Created 또는 409 TRIP_IDEMPOTENCY_KEY_REUSED
    end
```

- 앱은 생성 시도마다 새 키를 만든다.
- 응답을 받지 못해 같은 요청을 다시 보낼 때만 앱은 같은 키를 쓴다.
- 서버는 요청자 인증과 본문 검증을 고유키 조회보다 먼저 실행한다.
- 본문 검증 범위는 필수값, 형식과 범위, 여행 기간 순서, `countryCode`와 `customCountryName`의 조합이다.
- 서버는 본문 검증을 통과한 같은 키의 요청을 같은 생성 요청의 재시도로 보고 처음 요청의 본문과 비교하지 않는다.
- 고유키로 찾은 여행을 같은 회원이 만들었으면 서버는 `201 Created`, `Location`과 그 여행의 현재 정보를 담은 `data`를 반환한다.

### 트랜잭션과 동시성

- 서버는 여행, 관리자 참여 정보와 고유키의 저장을 한 트랜잭션으로 묶는다.
- 서버는 여행 생성 처리 전체를 한 트랜잭션으로 묶지 않는다. PostgreSQL은 오류가 난 트랜잭션에서 조회를 실행할 수 없기 때문이다.
- 고유키 중복으로 저장에 실패하면 서버는 그 트랜잭션을 롤백한다.
- 롤백한 뒤 서버는 새 트랜잭션에서 고유키로 여행을 다시 조회한다. 이유: [ADR trip-idempotency-requery](../adr/2026-11-22-trip-idempotency-requery.md)
- 같은 키의 요청이 동시에 오면 서버는 여행을 하나만 만든다.
- 같은 키의 동시 요청 중 늦게 처리한 요청에 서버는 재요청과 같은 응답을 보낸다.

### 실패 처리

- 키가 없거나 UUID 형식이 아니면 서버는 `400`으로 거절한다.
- 요청 본문이 유효하지 않으면 서버는 이미 사용한 키여도 고유키를 조회하지 않고 `400`으로 거절한다.
- 다른 회원이 이미 사용한 키이면 서버는 기존 여행 정보를 반환하지 않고 `409 TRIP_IDEMPOTENCY_KEY_REUSED`로 거절한다.
- 그 키로 만든 여행이 삭제되었으면 서버는 `409 TRIP_IDEMPOTENCY_KEY_REUSED`로 거절한다.
- 다시 조회했을 때 여행 행이 없으면 서버는 `409 TRIP_IDEMPOTENCY_KEY_REUSED`로 거절한다.
- 저장 실패의 SQLSTATE가 `23505`이고 위반한 제약이 `uq_trip_idempotency_key`일 때만 서버는 고유키 중복으로 판단한다.
- 저장 중 하나라도 실패하면 서버는 여행, 관리자 참여 정보와 고유키를 모두 롤백한다.

### 검증

- 같은 키의 요청이 동시에 오면 서버는 여행과 관리자 참여 정보를 한 번만 만든다.
- 응답을 받지 못한 뒤 같은 키로 다시 요청하면 서버는 처음 만든 여행을 `201 Created`로 반환한다.
- 저장 중 관리자 참여 정보 저장이 실패하면 서버는 여행과 고유키도 저장하지 않는다.
- 다른 회원이 사용한 키로 요청하면 서버는 `409 TRIP_IDEMPOTENCY_KEY_REUSED`로 거절한다.
- 삭제한 여행의 키로 요청하면 서버는 `409 TRIP_IDEMPOTENCY_KEY_REUSED`로 거절한다.
- 같은 회원이 같은 키로 본문 값을 바꿔 요청하면 서버는 처음 만든 여행을 반환한다.
