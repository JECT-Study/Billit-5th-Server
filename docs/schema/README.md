# billit

## Viewpoints

| Name                   | Description                                            |
| ---------------------- | ------------------------------------------------------ |
| [회원](viewpoint-0.md) | 회원, 약관과 동의 이력, 탈퇴 사유                      |
| [인증](viewpoint-1.md) | 로그인 세션, Apple refresh token과 로그인 이력         |
| [여행](viewpoint-2.md) | 여행과 여행 참여자                                     |
| [지출](viewpoint-3.md) | 지출, 지출 항목, 참여자별 부담 금액과 지출 임시저장본  |
| [환율](viewpoint-4.md) | 수동 환율과 기준 환율                                  |
| [정산](viewpoint-5.md) | 정산, 정산 대상 지출의 스냅숏, 정산 결과와 송금 관계   |
| [알림](viewpoint-6.md) | 기기별 푸시 토큰, 알림 설정, 알림함과 푸시 영수증 확인 |

## Tables

| Name                                                                  | Columns | Comment | Type       |
| --------------------------------------------------------------------- | ------- | ------- | ---------- |
| [public.member](public.member.md)                                     | 13      |         | BASE TABLE |
| [public.withdrawal_reason](public.withdrawal_reason.md)               | 5       |         | BASE TABLE |
| [public.trip](public.trip.md)                                         | 16      |         | BASE TABLE |
| [public.trip_member](public.trip_member.md)                           | 10      |         | BASE TABLE |
| [public.expense](public.expense.md)                                   | 25      |         | BASE TABLE |
| [public.expense_share_amount](public.expense_share_amount.md)         | 8       |         | BASE TABLE |
| [public.expense_item](public.expense_item.md)                         | 9       |         | BASE TABLE |
| [public.expense_item_member](public.expense_item_member.md)           | 6       |         | BASE TABLE |
| [public.manual_exchange_rate](public.manual_exchange_rate.md)         | 9       |         | BASE TABLE |
| [public.settlement](public.settlement.md)                             | 13      |         | BASE TABLE |
| [public.settlement_expense](public.settlement_expense.md)             | 14      |         | BASE TABLE |
| [public.transfer](public.transfer.md)                                 | 10      |         | BASE TABLE |
| [public.policy](public.policy.md)                                     | 8       |         | BASE TABLE |
| [public.member_consent](public.member_consent.md)                     | 9       |         | BASE TABLE |
| [public.auth_session](public.auth_session.md)                         | 10      |         | BASE TABLE |
| [public.apple_refresh_token](public.apple_refresh_token.md)           | 5       |         | BASE TABLE |
| [public.login_history](public.login_history.md)                       | 5       |         | BASE TABLE |
| [public.reference_exchange_rate](public.reference_exchange_rate.md)   | 6       |         | BASE TABLE |
| [public.settlement_expense_share](public.settlement_expense_share.md) | 5       |         | BASE TABLE |
| [public.expense_draft](public.expense_draft.md)                       | 20      |         | BASE TABLE |
| [public.push_device](public.push_device.md)                           | 6       |         | BASE TABLE |
| [public.notification_setting](public.notification_setting.md)         | 5       |         | BASE TABLE |
| [public.notification](public.notification.md)                         | 9       |         | BASE TABLE |
| [public.push_ticket](public.push_ticket.md)                           | 3       |         | BASE TABLE |
| [public.settlement_total](public.settlement_total.md)                 | 5       |         | BASE TABLE |
| [public.settlement_balance](public.settlement_balance.md)             | 6       |         | BASE TABLE |

## Stored procedures and functions

| Name                                  | ReturnType | Arguments          | Type     |
| ------------------------------------- | ---------- | ------------------ | -------- |
| public.delete_expired_pending_members | int4       | retention interval | FUNCTION |

## Enums

| Name                          | Values                                                                                          |
| ----------------------------- | ----------------------------------------------------------------------------------------------- |
| public.auth_provider          | GOOGLE, APPLE, KAKAO                                                                            |
| public.member_status          | PENDING, ACTIVE, WITHDRAWN                                                                      |
| public.trip_member_role       | ADMIN, MEMBER                                                                                   |
| public.payment_method         | CARD, CASH, TRAVEL_CARD                                                                         |
| public.rate_source            | AUTO, MANUAL                                                                                    |
| public.settlement_status      | DRAFT, IN_PROGRESS, COMPLETED, CANCELED                                                         |
| public.settlement_method      | SINGLE_CURRENCY, BY_CURRENCY                                                                    |
| public.split_type             | EQUAL, ITEM                                                                                     |
| public.exchange_method        | CASH, TRAVEL_CARD                                                                               |
| public.withdrawal_reason_type | SETTLEMENT_DONE, NO_CURRENCY, NO_FEATURE, OTHER_SERVICE, ETC                                    |
| public.policy_type            | TERMS, PRIVACY, MARKETING, OCR, AGE, USAGE_ANALYTICS, ERROR_ANALYTICS                           |
| public.consent_channel        | PUSH, NIGHT_PUSH                                                                                |
| public.consent_source         | SIGNUP, SETTINGS, RECONSENT, RECONFIRM                                                          |
| public.platform_type          | IOS, ANDROID                                                                                    |
| public.trip_status            | UNCONFIRMED, CONFIRMED                                                                          |
| public.login_history_type     | LOGIN, TOKEN_REFRESH                                                                            |
| public.trip_member_status     | MEMBER, GUEST, LEFT, WITHDRAWN                                                                  |
| public.notification_type      | SETTLEMENT_REQUESTED, SETTLEMENT_CANCELED, TRANSFER_RECEIVED, EXPENSE_CREATED, MARKETING_AGREED |

## Relations

```mermaid
erDiagram

"public.trip_member" }o--o| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.trip_member" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense" }o--|| "public.trip_member" : "FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)"
"public.expense" }o--o| "public.trip_member" : "FOREIGN KEY (edit_lock_owner_trip_member_id) REFERENCES trip_member(id)"
"public.expense" }o--|| "public.trip_member" : "FOREIGN KEY (payer_trip_member_id) REFERENCES trip_member(id)"
"public.expense" }o--o| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.expense_share_amount" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense_share_amount" }o--|| "public.trip_member" : "FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)"
"public.expense_share_amount" }o--|| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.expense_item" }o--|| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.expense_item_member" }o--|| "public.trip_member" : "FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)"
"public.expense_item_member" }o--|| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.expense_item_member" }o--|| "public.expense_item" : "FOREIGN KEY (expense_item_id) REFERENCES expense_item(id)"
"public.manual_exchange_rate" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.manual_exchange_rate" }o--|| "public.trip_member" : "FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)"
"public.settlement" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.settlement" }o--o| "public.trip_member" : "FOREIGN KEY (preparation_lock_owner_trip_member_id) REFERENCES trip_member(id)"
"public.settlement_expense" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.settlement_expense" }o--|| "public.trip_member" : "FOREIGN KEY (payer_trip_member_id) REFERENCES trip_member(id)"
"public.settlement_expense" }o--|| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.settlement_expense" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.transfer" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.transfer" }o--|| "public.trip_member" : "FOREIGN KEY (receiver_trip_member_id) REFERENCES trip_member(id)"
"public.transfer" }o--|| "public.trip_member" : "FOREIGN KEY (sender_trip_member_id) REFERENCES trip_member(id)"
"public.transfer" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.member_consent" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.member_consent" }o--|| "public.policy" : "FOREIGN KEY (policy_id) REFERENCES policy(id)"
"public.auth_session" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.apple_refresh_token" |o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.login_history" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.settlement_expense_share" }o--|| "public.trip_member" : "FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)"
"public.settlement_expense_share" }o--|| "public.settlement_expense" : "FOREIGN KEY (settlement_expense_id) REFERENCES settlement_expense(id)"
"public.expense_draft" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense_draft" }o--|| "public.trip_member" : "FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)"
"public.push_device" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.push_device" |o--|| "public.auth_session" : "FOREIGN KEY (auth_session_id) REFERENCES auth_session(id)"
"public.notification_setting" |o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.notification" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.notification" }o--o| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.notification" }o--o| "public.trip_member" : "FOREIGN KEY (actor_trip_member_id) REFERENCES trip_member(id)"
"public.notification" }o--o| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.notification" }o--o| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.settlement_total" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.settlement_balance" }o--|| "public.trip_member" : "FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)"
"public.settlement_balance" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"

"public.member" {
  bigint id ""
  auth_provider social_provider ""
  varchar_255_ social_provider_user_id ""
  varchar_10_ nickname ""
  timestamp_with_time_zone marketing_push_agreed_at ""
  timestamp_with_time_zone marketing_night_push_agreed_at ""
  timestamp_with_time_zone ocr_agreed_at ""
  member_status status ""
  timestamp_with_time_zone withdrawn_at ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
  varchar_255_ profile_image_key ""
  timestamp_with_time_zone registration_token_issued_at ""
}
"public.withdrawal_reason" {
  uuid id ""
  withdrawal_reason_type reason ""
  varchar_255_ other_reason_text ""
  date withdrawn_on ""
  uuid withdrawal_id ""
}
"public.trip" {
  bigint id ""
  varchar_15_ name ""
  date start_date ""
  date end_date ""
  varchar_3_ country_code ""
  character_3_ base_currency ""
  integer member_capacity ""
  timestamp_with_time_zone confirmed_at ""
  varchar_20_ invite_code ""
  timestamp_with_time_zone deleted_at ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
  varchar_10_ custom_country_name ""
  uuid idempotency_key ""
  trip_status status ""
  timestamp_with_time_zone records_deleted_at ""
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
"public.expense" {
  bigint id ""
  bigint trip_id FK ""
  uuid idempotency_key ""
  varchar_50_ name ""
  split_type split_type ""
  bigint original_amount ""
  bigint discount_amount ""
  bigint amount ""
  character_3_ currency ""
  date paid_date ""
  bigint payer_trip_member_id FK ""
  bigint created_by_trip_member_id FK ""
  payment_method payment_method ""
  numeric_24_12_ exchange_rate ""
  rate_source exchange_rate_source ""
  varchar_50_ exchange_rate_provider ""
  bigint krw_amount ""
  bigint edit_lock_owner_trip_member_id FK ""
  timestamp_with_time_zone edit_lock_expires_at ""
  uuid edit_lock_token ""
  bigint settlement_id FK ""
  timestamp_with_time_zone deleted_at ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
  date exchange_rate_base_date ""
}
"public.expense_share_amount" {
  bigint id ""
  bigint expense_id FK ""
  bigint trip_id FK ""
  bigint trip_member_id FK ""
  bigint amount ""
  bigint krw_amount ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.expense_item" {
  bigint id ""
  bigint expense_id FK ""
  varchar_50_ name ""
  bigint amount ""
  bigint discount_amount ""
  integer sort_order ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
  varchar_100_ original_name ""
}
"public.expense_item_member" {
  bigint id ""
  bigint expense_item_id FK ""
  bigint expense_id FK ""
  bigint trip_member_id FK ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.manual_exchange_rate" {
  bigint id ""
  bigint trip_id FK ""
  character_3_ currency ""
  numeric_24_12_ rate ""
  date exchange_date ""
  exchange_method exchange_method ""
  bigint created_by_trip_member_id FK ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.settlement" {
  bigint id ""
  bigint trip_id FK ""
  settlement_method settlement_method ""
  character_3_ settlement_currency ""
  settlement_status status ""
  timestamp_with_time_zone preparation_lock_expires_at ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
  bigint preparation_lock_owner_trip_member_id FK ""
  uuid preparation_lock_token ""
  timestamp_with_time_zone deleted_at ""
  timestamp_with_time_zone canceled_at ""
  timestamp_with_time_zone records_deleted_at ""
}
"public.settlement_expense" {
  bigint id ""
  bigint settlement_id FK ""
  bigint trip_id FK ""
  bigint expense_id FK ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
  varchar_50_ name ""
  date paid_date ""
  payment_method payment_method ""
  bigint payer_trip_member_id FK ""
  character_3_ currency ""
  bigint amount ""
  numeric_24_12_ exchange_rate ""
  bigint krw_amount ""
}
"public.transfer" {
  bigint id ""
  bigint settlement_id FK ""
  bigint trip_id FK ""
  bigint sender_trip_member_id FK ""
  bigint receiver_trip_member_id FK ""
  character_3_ currency ""
  bigint amount ""
  timestamp_with_time_zone received_at ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.policy" {
  bigint id ""
  policy_type type ""
  varchar_20_ version ""
  varchar_100_ title ""
  text content ""
  boolean is_required ""
  timestamp_with_time_zone effective_at ""
  timestamp_with_time_zone created_at ""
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
"public.reference_exchange_rate" {
  bigint id ""
  varchar_50_ provider ""
  character_3_ currency ""
  date base_date ""
  numeric_24_12_ rate ""
  timestamp_with_time_zone created_at ""
}
"public.settlement_expense_share" {
  bigint id ""
  bigint settlement_expense_id FK ""
  bigint trip_member_id FK ""
  bigint amount ""
  bigint krw_amount ""
}
"public.expense_draft" {
  bigint id ""
  bigint trip_id FK ""
  bigint created_by_trip_member_id FK ""
  uuid idempotency_key ""
  varchar_50_ name ""
  split_type split_type ""
  character_3_ currency ""
  date paid_date ""
  payment_method payment_method ""
  bigint payer_trip_member_id ""
  numeric_12_2_ amount ""
  numeric_12_2_ discount_amount ""
  numeric_24_12_ exchange_rate ""
  rate_source exchange_rate_source ""
  varchar_50_ exchange_rate_provider ""
  date exchange_rate_base_date ""
  jsonb trip_member_ids ""
  jsonb items ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.push_device" {
  bigint id ""
  uuid auth_session_id FK ""
  bigint member_id FK ""
  varchar_255_ push_token ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.notification_setting" {
  bigint member_id FK ""
  boolean is_settlement_push_enabled ""
  boolean is_received_push_enabled ""
  boolean is_expense_push_enabled ""
  timestamp_with_time_zone updated_at ""
}
"public.notification" {
  bigint id ""
  bigint member_id FK ""
  notification_type type ""
  bigint trip_id FK ""
  bigint actor_trip_member_id FK ""
  bigint settlement_id FK ""
  bigint expense_id FK ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone read_at ""
}
"public.push_ticket" {
  varchar_64_ id ""
  varchar_255_ push_token ""
  timestamp_with_time_zone created_at ""
}
"public.settlement_total" {
  bigint id ""
  bigint settlement_id FK ""
  character_3_ currency ""
  bigint amount ""
  integer expense_count ""
}
"public.settlement_balance" {
  bigint id ""
  bigint settlement_id FK ""
  bigint trip_member_id FK ""
  character_3_ currency ""
  bigint paid_amount ""
  bigint share_amount ""
}
```

---

> Generated by [tbls](https://github.com/k1LoW/tbls)
