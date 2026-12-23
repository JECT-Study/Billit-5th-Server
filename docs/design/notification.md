# 알림 설계서

## 개요

이 설계서는 푸시 토큰 저장, 알림 설정, 알림함 저장과 Expo Push Service를 통한 푸시 발송을 다룬다.
업무 규칙은 [알림 정책서](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/notification.md)를, 요청과 응답은 [알림 API 명세](../../src/main/resources/api-docs/domains/notification.yml)를 따른다.
알림을 만드는 정산 확정, 정산 취소, 수령 확인과 지출 저장의 처리는 [정산 설계서](settlement.md)와 [지출 설계서](expense.md)를 따른다.

## 푸시 기기

서버는 푸시 토큰을 [로그인 세션](authentication.md#토큰과-로그인-세션)에 하나씩 연결해 저장한다.
로그아웃과 계정 전환은 세션 단위로 일어나므로, 세션에 토큰을 묶으면 기기 식별자 없이 그 기기의 토큰을 찾아 지울 수 있다.

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `push_device.id` | `BIGINT` | PK | 푸시 기기 ID |
| `push_device.auth_session_id` | `UUID` | NOT NULL, UNIQUE, FK `auth_session.id` | 토큰을 등록한 로그인 세션 |
| `push_device.member_id` | `BIGINT` | NOT NULL, FK `member.id` | 세션의 회원 |
| `push_device.push_token` | `VARCHAR(255)` | NOT NULL, UNIQUE | Expo 푸시 토큰 |
| `push_device.created_at` | `TIMESTAMPTZ` | NOT NULL | 처음 등록한 시각 |
| `push_device.updated_at` | `TIMESTAMPTZ` | NOT NULL | 토큰을 마지막으로 등록한 시각 |

- `auth_session_id`의 UNIQUE 제약은 세션 하나에 토큰 하나만 두게 한다.
- `push_token`의 UNIQUE 제약은 한 기기의 토큰이 두 계정에 함께 등록되지 않게 한다.
- `member_id`는 `auth_session.member_id`와 같은 값이며, 회원의 토큰을 세션 조회 없이 찾으려고 둔다. `member_id`에는 인덱스를 둔다.

### 처리 흐름

다음은 푸시 토큰 등록의 호출 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant DB as DB

    App->>Server: PUT /api/v1/me/push-token
    Server->>DB: BEGIN
    Server->>DB: 회원 행 SELECT FOR SHARE
    Server->>DB: 유효한 세션 행 SELECT FOR NO KEY UPDATE
    alt 유효한 세션
        Server->>DB: 세션의 다른 토큰 DELETE
        Server->>DB: push_device INSERT 또는 다른 세션의 같은 토큰 행 UPDATE
        Server->>DB: COMMIT
        Server-->>App: 204 No Content
    else 탈퇴한 회원이거나 세션 없음
        Server->>DB: ROLLBACK
        Server-->>App: 401 COMMON_UNAUTHORIZED
    end
```

- 서버는 Access Token의 `sid` 클레임으로 세션을 찾고, `sub` 클레임의 회원과 세션의 회원이 같을 때만 저장한다.
- 로그아웃하면 서버는 한 트랜잭션에서 세션의 `revoked_at`을 기록하고 그 세션의 `push_device` 행을 삭제한다.
- 회원이 탈퇴하면 서버는 탈퇴 트랜잭션에서 그 회원의 `push_device` 행을 `auth_session` 행보다 먼저 삭제한다.
- 리프레시 토큰 재사용으로 세션을 종료하면 서버는 `push_device` 행을 삭제하지 않는다. 발송할 때 종료된 세션의 토큰을 제외한다([쿼리](#쿼리-2)).
- Expo가 토큰을 쓸 수 없다고 응답하면 서버는 그 토큰의 `push_device` 행을 삭제한다([발송 실패 처리](#실패-처리-2)).
- 알림 설정이 모두 꺼지면 서버는 설정을 바꾸는 트랜잭션에서 그 회원의 `push_device` 행을 모두 삭제한다([알림 설정](#알림-설정)).

### 쿼리

다음 쿼리는 요청한 세션이 종료되지 않았는지 확인하고 세션 행을 잠근다.
세션은 인증 업무의 데이터이므로 인증 업무의 Repository가 이 쿼리를 제공한다. 회원 행은 이 쿼리보다 먼저 공유 잠금으로 잠근다.

```sql
SELECT 1
FROM auth_session s
WHERE s.id = :authSessionId
  AND s.member_id = :memberId
  AND s.revoked_at IS NULL
FOR NO KEY UPDATE;
```

다음 두 쿼리는 세션의 기존 토큰을 지우고, 같은 토큰이 다른 세션에 있으면 그 행을 요청한 세션으로 옮긴다.
잠금과 같은 트랜잭션에서 실행한다.

```sql
DELETE FROM push_device
WHERE auth_session_id = :authSessionId
  AND push_token <> :pushToken;

INSERT INTO push_device (auth_session_id, member_id, push_token, created_at, updated_at)
VALUES (:authSessionId, :memberId, :pushToken, :now, :now)
ON CONFLICT ON CONSTRAINT uq_push_device_push_token
DO UPDATE SET auth_session_id = EXCLUDED.auth_session_id,
              member_id = EXCLUDED.member_id,
              created_at = EXCLUDED.created_at,
              updated_at = EXCLUDED.updated_at
WHERE push_device.auth_session_id <> EXCLUDED.auth_session_id;
```

토큰을 다른 세션에서 옮겨 오면 새 세션의 등록으로 보고 `created_at`을 새로 쓴다. 같은 세션이 같은 토큰을 다시 등록하면 행을 바꾸지 않는다.

### 트랜잭션과 동시성

- 서버는 잠금, 세션의 기존 토큰 삭제와 저장을 한 트랜잭션에서 처리한다.
- 등록은 회원 행, 세션 행 순서로 잠근다. 탈퇴도 회원 행을 먼저 잠그므로 두 요청은 차례로 처리된다.
- 탈퇴가 먼저 회원 행을 잠그면 등록은 탈퇴가 커밋된 뒤 탈퇴한 회원으로 보고 거절한다. 그래서 탈퇴가 `push_device`를 지운 뒤 `auth_session`을 지우기 전에 새 행이 생기지 않는다.
- 탈퇴는 회원 행을 잠근 뒤 그 회원의 세션 행을 모두 잠그고 `push_device` 행을 삭제한다. 로그아웃과 등록도 세션 행을 먼저 잠그므로, 세션 행과 `push_device` 행을 서로 반대 순서로 기다리는 교착이 생기지 않는다.
- 로그아웃은 세션 종료로 세션 행을 잠근다. 로그아웃이 먼저 커밋되면 등록은 종료된 세션으로 보고 거절하므로, 종료된 세션에 토큰이 남지 않는다.
- 같은 세션의 등록은 세션 행 잠금으로 차례로 처리된다.
- 두 기기가 서로의 토큰을 동시에 등록하면 교착 상태로 한 요청이 실패할 수 있다. 토큰은 기기마다 다르므로 드물고, 앱이 다음 시작 때 다시 등록하므로 따로 막지 않는다.
- 다른 세션 둘이 같은 토큰을 동시에 등록하면 늦은 요청이 `push_token`의 UNIQUE 충돌에서 앞선 행을 자기 세션으로 옮기므로, 두 요청 모두 성공하고 행은 하나 남는다.

### 실패 처리

- 회원이 탈퇴했거나, 요청한 세션이 없거나 종료되었거나 다른 회원의 세션이면 서버는 `401 COMMON_UNAUTHORIZED`로 거절한다.
- 등록을 거절하면 서버는 아무 행도 바꾸지 않는다.
- `pushToken`이 Expo 푸시 토큰 형식이 아니면 서버는 `400 COMMON_INVALID_REQUEST`로 거절한다.
- 로그아웃 중 `push_device` 삭제가 실패하면 서버는 세션 종료도 롤백한다.

### 검증

- 회원이 처음 토큰을 등록하면 서버는 요청한 세션에 `push_device` 행 하나를 저장한다.
- 같은 세션이 다른 토큰으로 다시 등록하면 서버는 세션의 이전 행을 삭제하고 새 토큰의 행 하나를 저장한다. 행의 `id`와 `created_at`은 새로 정해진다.
- 같은 세션이 같은 토큰을 다시 등록하면 서버는 행을 바꾸지 않는다.
- 다른 계정의 세션이 같은 토큰을 등록하면 서버는 이전 세션의 행을 요청한 세션으로 옮긴다.
- 다른 계정의 두 세션이 같은 토큰을 동시에 등록하면 두 요청 모두 성공하고 그 토큰의 행은 하나 남는다.
- 종료된 세션으로 등록하면 서버는 `401`로 거절하고 행을 저장하지 않는다.
- 다른 회원의 세션 ID로 등록하면 서버는 `401`로 거절하고 그 세션의 토큰을 바꾸지 않는다.
- 로그아웃과 등록이 동시에 들어와도 종료된 세션의 `push_device` 행은 남지 않는다.
- 탈퇴와 등록이 동시에 들어와도 탈퇴는 성공하고 그 회원의 `push_device` 행은 남지 않는다.
- 로그아웃하면 서버는 그 세션의 `push_device` 행만 삭제하고 같은 회원의 다른 세션 행을 유지한다.
- 회원이 탈퇴하면 서버는 그 회원의 `push_device` 행을 모두 삭제한다.

## 알림 설정

서버는 회원이 설정을 처음 바꿀 때 `notification_setting` 행을 만들고, 행이 없는 회원은 정산 요청, 수령 확인과 지출 등록 설정이 모두 켜진 것으로 본다.
마케팅 알림 설정은 광고성 정보 수신 동의이므로 `notification_setting`이 아니라 `member.marketing_push_agreed_at`에 저장한다. 저장 구조는 [유저 설계서](user.md#가입-동의와-선택-동의)를 따른다.

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `notification_setting.member_id` | `BIGINT` | PK, FK `member.id` | 설정의 회원 |
| `notification_setting.is_settlement_push_enabled` | `BOOLEAN` | NOT NULL | 정산 요청과 정산 취소 알림의 푸시 수신 여부 |
| `notification_setting.is_received_push_enabled` | `BOOLEAN` | NOT NULL | 수령 확인 알림의 푸시 수신 여부 |
| `notification_setting.is_expense_push_enabled` | `BOOLEAN` | NOT NULL | 지출 등록 알림의 푸시 수신 여부 |
| `notification_setting.updated_at` | `TIMESTAMPTZ` | NOT NULL | 설정을 마지막으로 바꾼 시각 |

- 서버는 가입할 때 `notification_setting` 행을 만들지 않는다. 기존 회원의 행을 미리 만들 필요가 없다.
- 회원이 탈퇴하면 서버는 탈퇴 트랜잭션에서 그 회원의 `notification_setting` 행을 삭제한다.
- 마케팅 알림 설정은 `member.marketing_push_agreed_at`이 NULL이면 꺼짐, 값이 있으면 켜짐이다. 가입한 직후에는 NULL이다.

### 처리 흐름

다음은 마케팅 알림을 켜는 요청의 호출 순서다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant Worker as 알림 작업
    participant DB as DB
    participant Expo as Expo Push Service

    App->>Server: PATCH /api/v1/me/notification-settings
    Server->>DB: BEGIN
    Server->>DB: 회원 행 SELECT FOR NO KEY UPDATE
    Server->>DB: marketing_push_agreed_at 조건부 UPDATE
    alt 1건 갱신
        Server->>DB: member_consent INSERT
        Server->>DB: COMMIT
        Server-)Worker: 마케팅 수신 동의 알림 이벤트
        Server-->>App: 200 OK
        Worker->>DB: notification INSERT와 COMMIT
        Worker->>Expo: POST /--/api/v2/push/send
    else 0건 갱신
        Server->>DB: COMMIT
        Server-->>App: 200 OK
    end
```

- 마케팅 알림을 끄는 요청은 `marketing_push_agreed_at`을 NULL로 바꾸고 `agreed = false`인 `member_consent` 행을 추가하며, 알림 이벤트를 발행하지 않는다.
- 같은 요청에 다른 설정이 있으면 서버는 같은 트랜잭션에서 `notification_setting`도 함께 바꾼다.
- 요청이 설정을 하나 이상 포함하고 변경 뒤 네 설정이 모두 꺼졌으면 서버는 같은 트랜잭션에서 그 회원의 `push_device` 행을 모두 삭제한다.
- 알림 작업은 [알림 발송과 알림함](#알림-발송과-알림함)과 같은 순서로 알림을 저장하고 푸시를 보내며, 받는 회원은 요청한 회원 본인이다.

### 쿼리

다음 쿼리는 요청에 포함된 설정만 바꾸고, 행이 없으면 생략한 설정을 켜진 값으로 만든다.
`:settlement`, `:received`, `:expense`는 요청에서 생략하면 NULL이다.

```sql
INSERT INTO notification_setting (
    member_id, is_settlement_push_enabled, is_received_push_enabled, is_expense_push_enabled, updated_at
)
VALUES (:memberId, COALESCE(:settlement, TRUE), COALESCE(:received, TRUE), COALESCE(:expense, TRUE), :now)
ON CONFLICT (member_id) DO UPDATE SET
    is_settlement_push_enabled = COALESCE(:settlement, notification_setting.is_settlement_push_enabled),
    is_received_push_enabled = COALESCE(:received, notification_setting.is_received_push_enabled),
    is_expense_push_enabled = COALESCE(:expense, notification_setting.is_expense_push_enabled),
    updated_at = :now;
```

다음 쿼리는 변경 뒤 네 설정이 모두 꺼졌을 때만 회원이 로그인한 모든 기기의 토큰을 삭제한다.
설정을 저장한 뒤 회원 행을 잠근 같은 트랜잭션에서 실행하며, `notification_setting` 행이 없으면 세 설정이 켜진 것이므로 삭제하지 않는다.

```sql
DELETE FROM push_device d
WHERE d.member_id = :memberId
  AND EXISTS (
      SELECT 1
      FROM notification_setting s
      WHERE s.member_id = :memberId
        AND NOT s.is_settlement_push_enabled
        AND NOT s.is_received_push_enabled
        AND NOT s.is_expense_push_enabled
  )
  AND EXISTS (
      SELECT 1
      FROM member m
      WHERE m.id = :memberId AND m.marketing_push_agreed_at IS NULL
  );
```

다음 쿼리는 마케팅 알림을 켜고, 이미 켜져 있으면 바꾸지 않는다.
갱신이 1건이면 서버는 같은 트랜잭션에서 `MARKETING` 현재 약관에 `channel = 'PUSH'`, `agreed = TRUE`, `source = 'SETTINGS'`인 `member_consent` 행을 추가한다.

```sql
UPDATE member
SET marketing_push_agreed_at = :now
WHERE id = :memberId AND status = 'ACTIVE' AND marketing_push_agreed_at IS NULL;
```

다음 쿼리는 마케팅 알림을 끄고, 이미 꺼져 있으면 바꾸지 않는다.
갱신이 1건이면 서버는 `agreed = FALSE`인 `member_consent` 행을 추가한다.

```sql
UPDATE member
SET marketing_push_agreed_at = NULL
WHERE id = :memberId AND status = 'ACTIVE' AND marketing_push_agreed_at IS NOT NULL;
```

### 트랜잭션과 동시성

- 서버는 마케팅 알림 설정의 변경, 동의 기록 추가와 `notification_setting`의 변경을 한 트랜잭션에서 처리하고, 커밋한 뒤에 성공 응답을 보낸다.
- 서버는 회원 행을 `FOR NO KEY UPDATE`로 먼저 잠근다. 같은 회원의 동시 변경이 같은 동의 기록을 중복해서 추가하는 것을 막고, 탈퇴와 겹치면 탈퇴 트랜잭션과 순서를 정하기 위해서다.
- 회원이 탈퇴했으면 서버는 `401`로 거절하고 설정과 동의 기록을 바꾸지 않는다.
- 조건부 갱신이 0건이면 서버는 동의 기록을 추가하지 않고 알림 이벤트도 발행하지 않는다.
- 서버는 `push_device` 행을 회원 행을 잠근 뒤에 삭제한다. 토큰 등록도 회원 행을 `FOR SHARE`로 먼저 잠그므로 두 요청은 차례로 처리된다.
- 모든 설정이 꺼진 뒤 커밋된 토큰 등록은 저장한다. 발송할 때 서버가 설정이 꺼진 회원을 제외하므로 이 토큰으로는 푸시가 가지 않는다.
- 로그아웃은 세션 행을 먼저 잠그고 그 세션의 `push_device` 행을 삭제하며 설정 변경은 세션 행을 잠그지 않으므로, 두 요청이 서로 반대 순서로 기다리는 교착이 생기지 않는다.

### 실패 처리

- 마케팅 알림 설정 변경이나 동의 기록 추가가 실패하면 서버는 변경을 모두 롤백하고 `500`으로 응답한다.
- 현재 `MARKETING` 약관 행이 없으면 서버는 변경을 모두 롤백하고 `500`으로 응답한다.
- `push_device` 행 삭제가 실패하면 서버는 설정 변경도 모두 롤백하고 `500`으로 응답한다.

### 검증

- 설정을 바꾼 적이 없는 회원이 조회하면 서버는 정산 요청, 수령 확인과 지출 등록 설정을 `true`로, 마케팅 알림 설정을 `false`로 반환한다.
- 회원이 마케팅 알림을 켜면 서버는 `marketing_push_agreed_at`에 시각을 채우고 `agreed = true`, `source = SETTINGS`인 동의 기록을 추가한다.
- 회원이 마케팅 알림을 끄면 서버는 `marketing_push_agreed_at`을 NULL로 바꾸고 `agreed = false`인 동의 기록을 추가한다.
- 이미 켜진 마케팅 알림을 다시 켜면 서버는 동의 기록을 추가하지 않고 알림도 만들지 않는다.
- 회원이 마케팅 알림을 켜면 서버는 그 회원의 알림함에 마케팅 수신 동의 알림을 저장하고 푸시를 보낸다.
- 회원이 마케팅 알림을 끄면 서버는 알림을 저장하지 않는다.
- 마케팅 알림을 켜면서 `platform`이나 `appVersion`을 보내지 않으면 서버는 `400`으로 거절하고 설정을 바꾸지 않는다.
- 회원이 `isExpensePushEnabled`만 `false`로 보내면 서버는 나머지 두 설정을 바꾸지 않는다.
- 모든 필드를 생략하면 서버는 설정을 바꾸지 않는다.
- 필드에 null을 보내면 서버는 `400`으로 거절한다.
- 회원이 네 설정을 모두 끄면 서버는 그 회원의 모든 세션의 `push_device` 행을 삭제한다.
- 네 설정 중 하나라도 켜져 있으면 서버는 그 회원의 `push_device` 행을 유지한다.
- 마케팅 알림만 켜진 회원이 나머지 세 설정을 끄면 서버는 `push_device` 행을 유지한다.
- 세 설정이 꺼진 회원이 마케팅 알림을 끄면 서버는 `push_device` 행을 삭제한다.
- 설정을 바꾼 적이 없는 회원이 `isExpensePushEnabled`만 `false`로 보내면 서버는 `push_device` 행을 유지한다.
- 모든 필드를 생략하면 서버는 `push_device` 행을 삭제하지 않는다.
- 네 설정을 끈 뒤 하나를 다시 켜도 서버는 삭제한 `push_device` 행을 복원하지 않는다.
- 설정 변경과 토큰 등록이 동시에 요청되어도 두 요청 모두 성공한다.
- `push_device` 행 삭제가 실패하면 서버는 `notification_setting`과 `member.marketing_push_agreed_at`의 변경을 롤백한다.

## 알림 발송과 알림함

서버는 알림의 원인이 된 트랜잭션을 커밋한 뒤 비동기로 알림함 행을 저장하고 푸시를 보낸다.
알림함의 문구는 저장하지 않고, 조회할 때 여행 이름과 여행방 닉네임으로 만든다.

### 저장 데이터

| 이름 | 타입 | 제약 | 뜻 |
| --- | --- | --- | --- |
| `notification.id` | `BIGINT` | PK | 알림 ID |
| `notification.member_id` | `BIGINT` | NOT NULL, FK `member.id` | 알림을 받은 회원 |
| `notification.type` | `notification_type` | NOT NULL | 알림 종류. `SETTLEMENT_REQUESTED`, `SETTLEMENT_CANCELED`, `TRANSFER_RECEIVED`, `EXPENSE_CREATED`, `MARKETING_AGREED` 중 하나 |
| `notification.trip_id` | `BIGINT` | NULL, FK `trip.id` | 알림이 생긴 여행. NULL이면 마케팅 수신 동의 알림 |
| `notification.actor_trip_member_id` | `BIGINT` | NULL, FK `trip_member.id` | 문구의 `○○`에 들어갈 참여자. 수령 확인은 수령인, 지출 등록은 기록자. NULL이면 정산 요청이나 정산 취소 |
| `notification.settlement_id` | `BIGINT` | NULL, FK `settlement.id` | 알림의 정산. NULL이면 지출 등록이나 마케팅 수신 동의 |
| `notification.expense_id` | `BIGINT` | NULL, FK `expense.id` | 알림의 지출. NULL이면 지출 등록이 아님 |
| `notification.created_at` | `TIMESTAMPTZ` | NOT NULL | 알림을 저장한 시각 |
| `notification.read_at` | `TIMESTAMPTZ` | NULL | 회원이 알림을 읽은 시각. NULL이면 읽지 않은 알림 |
| `push_ticket.id` | `VARCHAR(64)` | PK | Expo가 발송 요청마다 돌려준 티켓 ID |
| `push_ticket.push_token` | `VARCHAR(255)` | NOT NULL | 티켓을 받은 푸시 토큰 |
| `push_ticket.created_at` | `TIMESTAMPTZ` | NOT NULL | 발송을 요청한 시각 |

- `notification`에는 `CHECK ((type = 'EXPENSE_CREATED') = (expense_id IS NOT NULL))`, `CHECK ((type IN ('EXPENSE_CREATED', 'MARKETING_AGREED')) = (settlement_id IS NULL))`, `CHECK ((type IN ('TRANSFER_RECEIVED', 'EXPENSE_CREATED')) = (actor_trip_member_id IS NOT NULL))`, `CHECK ((type = 'MARKETING_AGREED') = (trip_id IS NULL))` 제약을 둔다.
- `notification`에는 목록 조회를 위해 `(member_id, created_at DESC, id DESC)` 인덱스를, 보관 기간 삭제를 위해 `created_at` 인덱스를 둔다.
- 서버는 알림 문구와 금액을 `notification`에 저장하지 않는다.
- 마케팅 수신 동의 알림의 문구는 고정이므로 여행 이름과 참여자 이름을 읽지 않고 문구를 만든다([알림 문구](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/notification.md#마케팅-수신-동의-알림)).
- `push_ticket`은 [처리 흐름](#처리-흐름-2)의 영수증 확인이 끝나면 삭제한다. `push_token`은 `push_device`가 삭제돼도 결과를 확인할 수 있도록 FK를 두지 않는다.

### 처리 흐름

다음은 정산 확정을 예로 든 알림 발송의 호출 순서다.
정산 취소, 수령 확인과 지출 저장도 같은 순서를 따른다.

```mermaid
sequenceDiagram
    autonumber
    participant App as 앱
    participant Server as 서버
    participant Worker as 알림 작업
    participant DB as DB
    participant Expo as Expo Push Service

    App->>Server: 정산 확정 요청
    Server->>DB: 정산 확정 COMMIT
    Server-->>App: 정산 확정 응답
    Server-)Worker: 알림 이벤트
    Worker->>DB: 받는 회원 조회
    Worker->>DB: notification INSERT와 COMMIT
    Worker->>DB: 푸시 설정이 켜진 회원의 유효한 세션 토큰 조회
    Worker->>Expo: POST /--/api/v2/push/send (100건씩)
    Expo-->>Worker: 티켓 목록
    Worker->>DB: push_ticket INSERT, 즉시 실패한 토큰의 push_device DELETE
```

- 서버는 원인 트랜잭션 안에서 알림 이벤트를 발행하고, 커밋한 뒤에만 알림 작업을 실행한다. 원인 트랜잭션이 롤백되면 알림을 보내지 않는다.
- 알림 작업은 요청을 처리한 스레드가 아닌 별도 스레드에서 실행하므로, 알림 처리 시간은 원인 요청의 응답 시간에 더해지지 않는다.
- 받는 회원은 [알림 종류](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/notification.md#알림-종류)의 기준으로 [쿼리](#쿼리-2)에서 정한다.
- 푸시의 본문은 알림 문구와 같다. 문구는 알림을 저장할 때 읽은 여행 이름과 참여자 이름으로 만든다.
- 서버는 앱이 화면을 열 수 있도록 [푸시 데이터](#푸시-데이터)의 값을 푸시의 `data`에 넣는다.
- 서버는 푸시를 보낼 때 Expo 접근 토큰을 붙인다. 토큰 설정은 서버 저장소의 환경 설정 문서에서 관리한다.

Expo는 발송 요청에 티켓을 먼저 돌려주고, 실제 전달 결과는 영수증으로 나중에 알려 준다.
서버 배치는 15분마다 만든 지 15분이 지난 `push_ticket`의 영수증을 Expo에 요청한다(한 번에 1,000건 이하).

- 영수증이 `DeviceNotRegistered` 오류이면 서버는 그 토큰의 `push_device` 행을 삭제한다.
- 영수증이 아직 없는 티켓은 남겨 두고 다음 실행에서 다시 확인한다.
- 영수증을 받은 티켓은 오류 여부와 관계없이 `push_ticket`에서 삭제한다.
- Expo는 영수증을 24시간 동안 보관하므로, 서버는 만든 지 24시간이 지난 티켓을 영수증 없이 삭제한다.

다음은 알림함 조회와 보관 기간의 처리다.

- 서버는 알림함 조회에서 받은 지 30일이 지난 알림을 제외한다.
- 서버 배치는 매일 받은 지 30일이 지난 `notification` 행을 삭제한다.
- 서버는 문구의 여행 이름과 `○○`을 조회할 때의 `trip.name`과 `trip_member.trip_nickname`으로 만든다.
- `○○`의 참여자가 탈퇴 회원이면 서버는 [유저 설계서](user.md#처리-흐름)와 같은 방식으로 `탈퇴한 사용자 N`을 계산한다.
- `○○`의 참여자가 나간 회원이면 서버는 [여행 설계서](trip.md#처리-흐름)와 같은 방식으로 `나간 회원 N`을 계산한다.
- `isTripAvailable`은 여행의 `deleted_at`이 NULL이고 받은 회원의 `trip_member.status`가 `MEMBER`일 때 `true`다. 마케팅 수신 동의 알림은 여행이 없으므로 `false`다.

다음은 읽음 처리다.

- 회원이 알림 하나를 누르면 서버는 그 알림의 `read_at`을 채운다. 이미 채워져 있으면 바꾸지 않는다.
- 회원이 모두 읽음을 누르면 서버는 그 회원의 30일 안 알림 중 `read_at`이 NULL인 행을 한 번의 UPDATE로 채운다. UPDATE가 실행된 뒤에 커밋된 알림은 읽지 않은 알림으로 남는다.
- 알림함 목록 조회는 `read_at`을 바꾸지 않는다.
- 안 읽은 알림 개수는 알림함 목록과 같은 30일 범위에서 센다.

#### 푸시 데이터

서버는 Expo Push Service로 푸시를 보낸다. 푸시의 본문은 알림함의 `message`와 같고, 제목은 넣지 않는다.
앱은 푸시를 눌렀을 때 푸시의 `data`로 알림함과 같은 화면을 연다.
`data`의 값은 모두 문자열이며, 값이 없는 키는 넣지 않는다.

```json
{
  "notificationId": "501",
  "type": "SETTLEMENT_REQUESTED",
  "tripId": "10",
  "settlementId": "77"
}
```

| 키 | 포함 조건 | 설명 |
| --- | --- | --- |
| `notificationId` | 항상 | 알림함의 `notificationId`와 같은 알림 ID |
| `type` | 항상 | [NotificationType](../../src/main/resources/api-docs/domains/notification.yml) |
| `tripId` | `MARKETING_AGREED`가 아닐 때 | 알림이 생긴 여행 ID |
| `settlementId` | `SETTLEMENT_REQUESTED`, `SETTLEMENT_CANCELED`, `TRANSFER_RECEIVED`일 때 | 정산 ID |
| `expenseId` | `EXPENSE_CREATED`일 때 | 지출 ID |

푸시의 `data`에는 `isTripAvailable`이 없다. 앱은 푸시를 받은 뒤 여행을 나갔거나 여행이 삭제됐을 수 있으므로, 화면을 열 때 받은 오류 응답에 따라 안내한다.

### 쿼리

다음 쿼리는 정산 요청과 정산 취소 알림을 받을 회원을 찾는다.
정산 취소 알림은 취소한 정산의 송금 관계로 찾으며, 취소한 정산은 [확정할 때의 송금 관계를 유지](https://github.com/JECT-Study/Billit-5th-Docs/blob/main/policy/settlement.md#정산-취소)하므로 같은 쿼리를 쓴다.

```sql
SELECT DISTINCT tm.member_id
FROM transfer t
JOIN trip_member tm
  ON tm.id IN (t.sender_trip_member_id, t.receiver_trip_member_id)
WHERE t.settlement_id = :settlementId
  AND tm.status = 'MEMBER'
  AND tm.role <> 'ADMIN';
```

다음 쿼리는 지출 등록 알림을 받을 회원을 찾는다.

```sql
SELECT DISTINCT tm.member_id
FROM expense e
JOIN trip_member tm ON tm.trip_id = e.trip_id
WHERE e.id = :expenseId
  AND tm.status = 'MEMBER'
  AND tm.id <> e.created_by_trip_member_id
  AND (
    tm.id = e.payer_trip_member_id
    OR tm.id IN (SELECT s.trip_member_id FROM expense_share_amount s WHERE s.expense_id = e.id)
  );
```

수령 확인 알림은 확인한 송금 관계의 `sender_trip_member_id`가 `MEMBER` 상태일 때 그 회원에게 보낸다.

다음 쿼리는 푸시를 보낼 토큰을 찾는다.
알림 설정과 토큰은 알림 업무의 Repository로, 세션은 인증 업무의 Repository로 따로 읽는다.
설정 행이 없는 회원은 모든 푸시를 받는다.
종료됐거나 Refresh Token이 만료된 세션은 기기가 로그아웃된 상태이므로 그 토큰으로는 보내지 않는다.

```sql
SELECT * FROM notification_setting WHERE member_id IN (:memberIds);

-- 알림 종류의 푸시 설정을 켠 회원만
SELECT * FROM push_device WHERE member_id IN (:enabledMemberIds);

SELECT id
FROM auth_session
WHERE id IN (:authSessionIds)
  AND revoked_at IS NULL
  AND refresh_token_expires_at > :now;
```

다음 쿼리는 `DeviceNotRegistered`인 토큰을 지운다.
`:sentAt`은 푸시를 보낸 시각이다. 그 뒤 다른 세션으로 옮겨 온 토큰은 새로 등록한 토큰이므로 지우지 않는다.

```sql
DELETE FROM push_device
WHERE push_token = :pushToken
  AND created_at <= :sentAt;
```

다음 쿼리는 알림함 목록을 조회한다.
여행 이름, 삭제 여부와 참여자는 여행 업무의 Repository로 페이지에 나온 여행마다 따로 읽어 문구와 `isTripAvailable`을 만든다.

```sql
SELECT *
FROM notification n
WHERE n.member_id = :memberId
  AND n.created_at >= :now - INTERVAL '30 days'
ORDER BY n.created_at DESC, n.id DESC
OFFSET :offset LIMIT :size;
```

다음 쿼리는 읽음 처리와 안 읽은 알림 개수다.
알림 하나 읽음은 한 번의 UPDATE로 처리한다. 이미 읽은 알림도 바뀐 행으로 세도록 `read_at`은 비어 있을 때만 채우며, 바뀐 행이 없으면 `404`로 응답한다.

```sql
UPDATE notification
SET read_at = COALESCE(read_at, :now)
WHERE id = :notificationId
  AND member_id = :memberId
  AND created_at >= :now - INTERVAL '30 days';

UPDATE notification
SET read_at = :now
WHERE member_id = :memberId
  AND created_at >= :now - INTERVAL '30 days'
  AND read_at IS NULL;

SELECT count(*)
FROM notification
WHERE member_id = :memberId
  AND created_at >= :now - INTERVAL '30 days'
  AND read_at IS NULL;
```

### 트랜잭션과 동시성

- 알림 작업은 한 이벤트의 `notification` 행을 한 트랜잭션에서 저장한다.
- 알림 작업은 저장 전에 받는 회원의 `member` 행을 회원 ID 순서로 공유 잠금으로 잠그고 탈퇴한 회원을 뺀다. 탈퇴도 회원 행을 먼저 잠그므로, 탈퇴가 알림을 지운 뒤 그 회원의 알림이 새로 생기지 않는다.
- 송금 관계의 회원과 지출의 결제자, 부담자, 기록자는 원인 처리가 이벤트에 담아 보낸다. 알림 작업은 그중 참여 중인 회원을 고를 때만 참여자 상태를 다시 읽는다.
- 알림 작업은 Expo 요청을 트랜잭션 밖에서 보낸다. 푸시 발송은 알림 저장과 다른 스레드 풀에서 실행해, Expo가 느려도 알림함 저장이 밀리지 않게 한다.
- 푸시를 보낼 토큰과 세션은 잠그지 않고 읽는다. 읽은 뒤 회원이 로그아웃하거나 탈퇴하면 그 기기에 푸시가 한 번 더 갈 수 있으며, 이 경쟁은 받아들인다.
- 알림 작업은 원인 트랜잭션을 커밋한 뒤의 데이터로 받는 회원을 정한다. 커밋과 알림 작업 사이에 회원이 여행을 나가면 그 회원은 알림을 받지 않는다.
- 알림 작업을 실행할 때 여행이 삭제됐으면 아무에게도 알림을 저장하지 않는다. 삭제된 여행에서도 수령 확인은 할 수 있으므로 수령 확인 알림도 이 기준으로 거른다.
- 회원이 탈퇴하면 서버는 탈퇴 트랜잭션에서 그 회원의 `notification` 행과, 그 회원의 토큰으로 보낸 `push_ticket` 행을 삭제한다. 탈퇴 회원이 `○○`인 다른 회원의 알림은 유지한다.
- 지출 행을 삭제하는 배치는 그 지출을 참조하는 `notification` 행을 지출 행보다 먼저 삭제한다.

### 실패 처리

- 알림 작업이 실패해도 서버는 원인 트랜잭션을 되돌리지 않는다.
- 커밋한 뒤 알림 작업을 실행하기 전에 서버가 종료되면 그 알림은 보내지 않는다. 서버는 알림 이벤트를 따로 저장하지 않는다.
- `notification` 저장이 실패하면 서버는 그 이벤트의 푸시를 보내지 않고 오류 로그를 남긴다.
- Expo가 `429`나 `5xx`로 응답하거나 응답하지 않으면 서버는 1초, 2초 간격으로 그 요청을 최대 2번 다시 보낸다.
- 응답 타임아웃 뒤 다시 보낸 요청은 Expo가 앞선 요청을 이미 처리했다면 같은 푸시를 한 번 더 보낼 수 있다. Expo 발송 API에는 중복 요청을 거르는 키가 없으므로 이 중복은 받아들인다.
- 다시 보낸 요청도 실패하거나 Expo가 그 밖의 `4xx`로 응답하면 서버는 알림함 행을 유지하고 그 푸시를 보내지 않는다. 서버는 실패를 오류 로그로 남긴다.
- 티켓이 `DeviceNotRegistered` 오류이면 서버는 영수증을 기다리지 않고 그 토큰의 `push_device` 행을 삭제한다.
- 티켓이나 영수증이 `DeviceNotRegistered`가 아닌 오류이면 서버는 토큰을 유지하고 오류 로그를 남긴다.
- 서버는 이 로그에 오류 코드와 Expo의 실패 설명을 남기고, 설명에 있는 푸시 토큰은 가린다.

### 검증

- 송금 관계가 있는 정산을 확정하면 서버는 관리자를 뺀 송금인과 수령인에게 정산 요청 알림을 저장한다.
- 송금 관계가 없는 정산을 확정하면 서버는 알림을 저장하지 않는다.
- 정산을 확정한 뒤 여행을 나간 회원에게 서버는 정산 취소 알림을 저장하지 않는다.
- 수령인이 `받았어요`를 확정하면 서버는 그 송금 관계의 송금인에게 수령 확인 알림을 저장한다.
- 지출을 저장하면 서버는 기록자를 뺀 결제자와 부담자에게 지출 등록 알림을 저장한다.
- 비로그인 참여자와 나간 회원에게 서버는 알림을 저장하지 않는다.
- 원인 트랜잭션이 롤백되면 서버는 알림을 저장하지 않는다.
- 푸시 설정을 끈 회원에게 서버는 알림함 행을 저장하고 푸시를 보내지 않는다.
- 마케팅 수신 동의 알림은 `trip_id`가 NULL로 저장되고, 알림함 목록에서 `tripId`가 null이며 `isTripAvailable`이 `false`다.
- 마케팅 수신 동의 알림의 푸시는 `member.marketing_push_agreed_at`이 NULL이 아닌 회원에게만 보낸다.
- 종료된 세션의 토큰으로 서버는 푸시를 보내지 않는다.
- 영수증이 `DeviceNotRegistered`이면 서버는 그 토큰의 `push_device` 행을 삭제한다.
- 받은 지 30일이 지난 알림은 알림함 조회에 포함되지 않는다.
- `○○`의 회원이 탈퇴하면 알림함 문구는 그 회원을 `탈퇴한 사용자 N`으로 표시한다.
- `○○`의 회원이 여행을 나가면 알림함 문구는 그 회원을 `나간 회원 N`으로 표시한다.
- 여행을 나간 회원이 알림함을 조회하면 그 여행 알림의 `isTripAvailable`은 `false`다.
- 알림 하나를 읽으면 그 알림만 `isRead`가 `true`가 되고 안 읽은 알림 개수가 하나 줄어든다.
- 모두 읽음 뒤에 저장된 알림은 읽지 않은 알림으로 남는다.
- 다른 회원의 알림을 읽음으로 바꾸려 하면 서버는 `404`로 응답하고 그 알림을 바꾸지 않는다.
- Expo가 `503`으로 응답한 뒤 다시 보낸 요청에 성공하면 서버는 푸시를 한 번만 보낸다.
- Expo 요청이 끝내 실패해도 서버는 원인 요청의 성공 응답과 알림함 행을 유지한다.
