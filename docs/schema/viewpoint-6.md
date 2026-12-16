# 알림

## Description

기기별 푸시 토큰, 알림 설정, 알림함과 푸시 영수증 확인

## Tables

### 알림

알림 업무가 소유하는 테이블

| Name                                                          | Columns | Comment | Type       |
| ------------------------------------------------------------- | ------- | ------- | ---------- |
| [public.push_device](public.push_device.md)                   | 6       |         | BASE TABLE |
| [public.notification_setting](public.notification_setting.md) | 5       |         | BASE TABLE |
| [public.notification](public.notification.md)                 | 9       |         | BASE TABLE |
| [public.push_ticket](public.push_ticket.md)                   | 3       |         | BASE TABLE |

### 다른 업무

외래 키로 참조하는 다른 업무의 테이블

| Name                                          | Columns | Comment | Type       |
| --------------------------------------------- | ------- | ------- | ---------- |
| [public.member](public.member.md)             | 13      |         | BASE TABLE |
| [public.trip](public.trip.md)                 | 16      |         | BASE TABLE |
| [public.trip_member](public.trip_member.md)   | 10      |         | BASE TABLE |
| [public.expense](public.expense.md)           | 25      |         | BASE TABLE |
| [public.settlement](public.settlement.md)     | 13      |         | BASE TABLE |
| [public.auth_session](public.auth_session.md) | 10      |         | BASE TABLE |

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
"public.settlement" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.settlement" }o--o| "public.trip_member" : "FOREIGN KEY (preparation_lock_owner_trip_member_id) REFERENCES trip_member(id)"
"public.auth_session" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.push_device" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.push_device" |o--|| "public.auth_session" : "FOREIGN KEY (auth_session_id) REFERENCES auth_session(id)"
"public.notification_setting" |o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.notification" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.notification" }o--o| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.notification" }o--o| "public.trip_member" : "FOREIGN KEY (actor_trip_member_id) REFERENCES trip_member(id)"
"public.notification" }o--o| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.notification" }o--o| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"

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
  bigint trip_id ""
  bigint member_id ""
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
  bigint trip_id ""
  uuid idempotency_key ""
  varchar_50_ name ""
  split_type split_type ""
  bigint original_amount ""
  bigint discount_amount ""
  bigint amount ""
  character_3_ currency ""
  date paid_date ""
  bigint payer_trip_member_id ""
  bigint created_by_trip_member_id ""
  payment_method payment_method ""
  numeric_24_12_ exchange_rate ""
  rate_source exchange_rate_source ""
  varchar_50_ exchange_rate_provider ""
  bigint krw_amount ""
  bigint edit_lock_owner_trip_member_id ""
  timestamp_with_time_zone edit_lock_expires_at ""
  uuid edit_lock_token ""
  bigint settlement_id ""
  timestamp_with_time_zone deleted_at ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
  date exchange_rate_base_date ""
}
"public.settlement" {
  bigint id ""
  bigint trip_id ""
  settlement_method settlement_method ""
  character_3_ settlement_currency ""
  settlement_status status ""
  timestamp_with_time_zone preparation_lock_expires_at ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
  bigint preparation_lock_owner_trip_member_id ""
  uuid preparation_lock_token ""
  timestamp_with_time_zone deleted_at ""
  timestamp_with_time_zone canceled_at ""
  timestamp_with_time_zone records_deleted_at ""
}
"public.auth_session" {
  uuid id ""
  bigint member_id ""
  varchar_64_ refresh_token_hash ""
  timestamp_with_time_zone refresh_token_expires_at ""
  varchar_64_ previous_refresh_token_hash ""
  timestamp_with_time_zone refresh_token_rotated_at ""
  timestamp_with_time_zone revoked_at ""
  bigint version ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.push_device" {
  bigint id ""
  uuid auth_session_id ""
  bigint member_id ""
  varchar_255_ push_token ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.notification_setting" {
  bigint member_id ""
  boolean is_settlement_push_enabled ""
  boolean is_received_push_enabled ""
  boolean is_expense_push_enabled ""
  timestamp_with_time_zone updated_at ""
}
"public.notification" {
  bigint id ""
  bigint member_id ""
  notification_type type ""
  bigint trip_id ""
  bigint actor_trip_member_id ""
  bigint settlement_id ""
  bigint expense_id ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone read_at ""
}
"public.push_ticket" {
  varchar_64_ id ""
  varchar_255_ push_token ""
  timestamp_with_time_zone created_at ""
}
```

---

> Generated by [tbls](https://github.com/k1LoW/tbls)
