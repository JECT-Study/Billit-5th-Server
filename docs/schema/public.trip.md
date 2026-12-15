# public.trip

## Columns

| Name                | Type                     | Default | Nullable | Children                                                                                                                                                                                                                                                                                                                                                                                                                                            | Comment |
| ------------------- | ------------------------ | ------- | -------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------- |
| id                  | bigint                   |         | false    | [public.trip_member](public.trip_member.md) [public.expense](public.expense.md) [public.expense_share_amount](public.expense_share_amount.md) [public.manual_exchange_rate](public.manual_exchange_rate.md) [public.settlement](public.settlement.md) [public.settlement_expense](public.settlement_expense.md) [public.transfer](public.transfer.md) [public.expense_draft](public.expense_draft.md) [public.notification](public.notification.md) |         |
| name                | varchar(15)              |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| start_date          | date                     |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| end_date            | date                     |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| country_code        | varchar(3)               |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| base_currency       | character(3)             |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| member_capacity     | integer                  |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| confirmed_at        | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| invite_code         | varchar(20)              |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| deleted_at          | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| created_at          | timestamp with time zone |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| updated_at          | timestamp with time zone |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| custom_country_name | varchar(10)              |         | true     |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| idempotency_key     | uuid                     |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| status              | trip_status              |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |
| records_deleted_at  | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                                                                                                                                                                     |         |

## Viewpoints

| Name                   | Definition                                             |
| ---------------------- | ------------------------------------------------------ |
| [여행](viewpoint-2.md) | 여행과 여행 참여자                                     |
| [지출](viewpoint-3.md) | 지출, 지출 항목, 참여자별 부담 금액과 지출 임시저장본  |
| [환율](viewpoint-4.md) | 수동 환율과 기준 환율                                  |
| [정산](viewpoint-5.md) | 정산, 정산 대상 지출의 스냅숏과 송금 관계              |
| [알림](viewpoint-6.md) | 기기별 푸시 토큰, 알림 설정, 알림함과 푸시 영수증 확인 |

## Constraints

| Name                          | Type        | Definition                                                                         |
| ----------------------------- | ----------- | ---------------------------------------------------------------------------------- |
| ck_trip_custom_country_name   | CHECK       | CHECK ((((country_code)::text = 'ETC'::text) = (custom_country_name IS NOT NULL))) |
| ck_trip_member_capacity_range | CHECK       | CHECK (((member_capacity >= 1) AND (member_capacity <= 10)))                       |
| ck_trip_valid_date_range      | CHECK       | CHECK ((end_date >= start_date))                                                   |
| pk_trip                       | PRIMARY KEY | PRIMARY KEY (id)                                                                   |
| uq_trip_invite_code           | UNIQUE      | UNIQUE (invite_code)                                                               |
| uq_trip_idempotency_key       | UNIQUE      | UNIQUE (idempotency_key)                                                           |

## Indexes

| Name                    | Definition                                                                               |
| ----------------------- | ---------------------------------------------------------------------------------------- |
| pk_trip                 | CREATE UNIQUE INDEX pk_trip ON public.trip USING btree (id)                              |
| uq_trip_invite_code     | CREATE UNIQUE INDEX uq_trip_invite_code ON public.trip USING btree (invite_code)         |
| uq_trip_idempotency_key | CREATE UNIQUE INDEX uq_trip_idempotency_key ON public.trip USING btree (idempotency_key) |

## Relations

```mermaid
erDiagram

"public.trip_member" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense_share_amount" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.manual_exchange_rate" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.settlement" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.settlement_expense" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.transfer" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense_draft" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.notification" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"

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
```

---

> Generated by [tbls](https://github.com/k1LoW/tbls)
