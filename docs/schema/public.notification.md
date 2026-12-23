# public.notification

## Columns

| Name                 | Type                     | Default | Nullable | Parents                                     | Comment |
| -------------------- | ------------------------ | ------- | -------- | ------------------------------------------- | ------- |
| id                   | bigint                   |         | false    |                                             |         |
| member_id            | bigint                   |         | false    | [public.member](public.member.md)           |         |
| type                 | notification_type        |         | false    |                                             |         |
| trip_id              | bigint                   |         | true     | [public.trip](public.trip.md)               |         |
| actor_trip_member_id | bigint                   |         | true     | [public.trip_member](public.trip_member.md) |         |
| settlement_id        | bigint                   |         | true     | [public.settlement](public.settlement.md)   |         |
| expense_id           | bigint                   |         | true     | [public.expense](public.expense.md)         |         |
| created_at           | timestamp with time zone |         | false    |                                             |         |
| read_at              | timestamp with time zone |         | true     |                                             |         |

## Viewpoints

| Name                   | Definition                                             |
| ---------------------- | ------------------------------------------------------ |
| [알림](viewpoint-6.md) | 기기별 푸시 토큰, 알림 설정, 알림함과 푸시 영수증 확인 |

## Constraints

| Name                                 | Type        | Definition                                                                                                                                        |
| ------------------------------------ | ----------- | ------------------------------------------------------------------------------------------------------------------------------------------------- |
| ck_notification_actor_trip_member_id | CHECK       | CHECK (((type = ANY (ARRAY['TRANSFER_RECEIVED'::notification_type, 'EXPENSE_CREATED'::notification_type])) = (actor_trip_member_id IS NOT NULL))) |
| ck_notification_expense_id           | CHECK       | CHECK (((type = 'EXPENSE_CREATED'::notification_type) = (expense_id IS NOT NULL)))                                                                |
| ck_notification_settlement_id        | CHECK       | CHECK (((type = ANY (ARRAY['EXPENSE_CREATED'::notification_type, 'MARKETING_AGREED'::notification_type])) = (settlement_id IS NULL)))             |
| ck_notification_trip_id              | CHECK       | CHECK (((type = 'MARKETING_AGREED'::notification_type) = (trip_id IS NULL)))                                                                      |
| fk_notification_member_id            | FOREIGN KEY | FOREIGN KEY (member_id) REFERENCES member(id)                                                                                                     |
| fk_notification_trip_id              | FOREIGN KEY | FOREIGN KEY (trip_id) REFERENCES trip(id)                                                                                                         |
| fk_notification_actor_trip_member_id | FOREIGN KEY | FOREIGN KEY (actor_trip_member_id) REFERENCES trip_member(id)                                                                                     |
| fk_notification_expense_id           | FOREIGN KEY | FOREIGN KEY (expense_id) REFERENCES expense(id)                                                                                                   |
| fk_notification_settlement_id        | FOREIGN KEY | FOREIGN KEY (settlement_id) REFERENCES settlement(id)                                                                                             |
| pk_notification                      | PRIMARY KEY | PRIMARY KEY (id)                                                                                                                                  |

## Indexes

| Name                                     | Definition                                                                                                                     |
| ---------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------ |
| pk_notification                          | CREATE UNIQUE INDEX pk_notification ON public.notification USING btree (id)                                                    |
| idx_notification_member_id_created_at_id | CREATE INDEX idx_notification_member_id_created_at_id ON public.notification USING btree (member_id, created_at DESC, id DESC) |
| idx_notification_created_at              | CREATE INDEX idx_notification_created_at ON public.notification USING btree (created_at)                                       |
| idx_notification_expense_id              | CREATE INDEX idx_notification_expense_id ON public.notification USING btree (expense_id)                                       |

## Relations

```mermaid
erDiagram

"public.notification" }o--|| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"
"public.notification" }o--o| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.notification" }o--o| "public.trip_member" : "FOREIGN KEY (actor_trip_member_id) REFERENCES trip_member(id)"
"public.notification" }o--o| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.notification" }o--o| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"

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
```

---

> Generated by [tbls](https://github.com/k1LoW/tbls)
