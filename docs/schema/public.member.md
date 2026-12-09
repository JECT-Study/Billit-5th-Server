# public.member

## Columns

| Name                           | Type                     | Default | Nullable | Children                                                                                                                                                                                                                                                                                                        | Comment |
| ------------------------------ | ------------------------ | ------- | -------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------- |
| id                             | bigint                   |         | false    | [public.member_pain_point](public.member_pain_point.md) [public.trip_member](public.trip_member.md) [public.member_consent](public.member_consent.md) [public.auth_session](public.auth_session.md) [public.apple_refresh_token](public.apple_refresh_token.md) [public.login_history](public.login_history.md) |         |
| social_provider                | auth_provider            |         | false    |                                                                                                                                                                                                                                                                                                                 |         |
| social_provider_user_id        | varchar(255)             |         | true     |                                                                                                                                                                                                                                                                                                                 |         |
| nickname                       | varchar(10)              |         | true     |                                                                                                                                                                                                                                                                                                                 |         |
| gender                         | gender                   |         | true     |                                                                                                                                                                                                                                                                                                                 |         |
| is_treasurer                   | boolean                  |         | true     |                                                                                                                                                                                                                                                                                                                 |         |
| marketing_push_agreed_at       | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                                 |         |
| marketing_night_push_agreed_at | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                                 |         |
| ocr_agreed_at                  | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                                 |         |
| status                         | member_status            |         | false    |                                                                                                                                                                                                                                                                                                                 |         |
| withdrawn_at                   | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                                 |         |
| created_at                     | timestamp with time zone |         | false    |                                                                                                                                                                                                                                                                                                                 |         |
| updated_at                     | timestamp with time zone |         | false    |                                                                                                                                                                                                                                                                                                                 |         |

## Viewpoints

| Name                   | Definition                                         |
| ---------------------- | -------------------------------------------------- |
| [회원](viewpoint-0.md) | 회원, 회원 pain point, 약관과 동의 이력, 탈퇴 사유 |
| [인증](viewpoint-1.md) | 로그인 세션, Apple refresh token과 로그인 이력     |
| [여행](viewpoint-2.md) | 여행과 여행 참여자                                 |

## Constraints

| Name                                              | Type        | Definition                                        |
| ------------------------------------------------- | ----------- | ------------------------------------------------- |
| pk_member                                         | PRIMARY KEY | PRIMARY KEY (id)                                  |
| uq_member_social_provider_social_provider_user_id | UNIQUE      | UNIQUE (social_provider, social_provider_user_id) |

## Indexes

| Name                                              | Definition                                                                                                                                    |
| ------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- |
| pk_member                                         | CREATE UNIQUE INDEX pk_member ON public.member USING btree (id)                                                                               |
| uq_member_social_provider_social_provider_user_id | CREATE UNIQUE INDEX uq_member_social_provider_social_provider_user_id ON public.member USING btree (social_provider, social_provider_user_id) |

## Relations

```mermaid
erDiagram

"public.member_pain_point" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.trip_member" }o--o| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.member_consent" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.auth_session" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.apple_refresh_token" |o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.login_history" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"

"public.member" {
  bigint id ""
  auth_provider social_provider ""
  varchar_255_ social_provider_user_id ""
  varchar_10_ nickname ""
  gender gender ""
  boolean is_treasurer ""
  timestamp_with_time_zone marketing_push_agreed_at ""
  timestamp_with_time_zone marketing_night_push_agreed_at ""
  timestamp_with_time_zone ocr_agreed_at ""
  member_status status ""
  timestamp_with_time_zone withdrawn_at ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.member_pain_point" {
  bigint id ""
  bigint member_id FK ""
  pain_point pain_point ""
  varchar_255_ other_reason_text ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.trip_member" {
  bigint id ""
  bigint trip_id FK ""
  bigint member_id FK ""
  varchar_10_ trip_nickname ""
  trip_member_role role ""
  timestamp_with_time_zone joined_at ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
  trip_member_status status ""
  timestamp_with_time_zone left_at ""
}
"public.member_consent" {
  bigint id ""
  bigint member_id FK ""
  bigint policy_id FK ""
  consent_channel channel ""
  boolean agreed ""
  consent_source source ""
  platform_type platform ""
  varchar_20_ app_version ""
  timestamp_with_time_zone created_at ""
}
"public.auth_session" {
  uuid id ""
  bigint member_id FK ""
  varchar_64_ refresh_token_hash ""
  timestamp_with_time_zone refresh_token_expires_at ""
  varchar_64_ previous_refresh_token_hash ""
  timestamp_with_time_zone refresh_token_rotated_at ""
  timestamp_with_time_zone revoked_at ""
  bigint version ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.apple_refresh_token" {
  bigint id ""
  bigint member_id FK ""
  varchar_1024_ encrypted_refresh_token ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.login_history" {
  bigint id ""
  bigint member_id FK ""
  login_history_type login_type ""
  varchar_45_ ip_address ""
  timestamp_with_time_zone occurred_at ""
}
```

---

> Generated by [tbls](https://github.com/k1LoW/tbls)
