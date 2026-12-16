# public.expense

## Columns

| Name                           | Type                     | Default | Nullable | Children                                                                                                                                                                                                                                                                        | Parents                                     | Comment |
| ------------------------------ | ------------------------ | ------- | -------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------- | ------- |
| id                             | bigint                   |         | false    | [public.expense_share_amount](public.expense_share_amount.md) [public.expense_item](public.expense_item.md) [public.expense_item_member](public.expense_item_member.md) [public.settlement_expense](public.settlement_expense.md) [public.notification](public.notification.md) |                                             |         |
| trip_id                        | bigint                   |         | false    |                                                                                                                                                                                                                                                                                 | [public.trip](public.trip.md)               |         |
| idempotency_key                | uuid                     |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| name                           | varchar(50)              |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| split_type                     | split_type               |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| original_amount                | bigint                   |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| discount_amount                | bigint                   | 0       | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| amount                         | bigint                   |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| currency                       | character(3)             |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| paid_date                      | date                     |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| payer_trip_member_id           | bigint                   |         | false    |                                                                                                                                                                                                                                                                                 | [public.trip_member](public.trip_member.md) |         |
| created_by_trip_member_id      | bigint                   |         | false    |                                                                                                                                                                                                                                                                                 | [public.trip_member](public.trip_member.md) |         |
| payment_method                 | payment_method           |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| exchange_rate                  | numeric(24,12)           |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| exchange_rate_source           | rate_source              |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| exchange_rate_provider         | varchar(50)              |         | true     |                                                                                                                                                                                                                                                                                 |                                             |         |
| krw_amount                     | bigint                   |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| edit_lock_owner_trip_member_id | bigint                   |         | true     |                                                                                                                                                                                                                                                                                 | [public.trip_member](public.trip_member.md) |         |
| edit_lock_expires_at           | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                 |                                             |         |
| edit_lock_token                | uuid                     |         | true     |                                                                                                                                                                                                                                                                                 |                                             |         |
| settlement_id                  | bigint                   |         | true     |                                                                                                                                                                                                                                                                                 | [public.settlement](public.settlement.md)   |         |
| deleted_at                     | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                 |                                             |         |
| created_at                     | timestamp with time zone |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| updated_at                     | timestamp with time zone |         | false    |                                                                                                                                                                                                                                                                                 |                                             |         |
| exchange_rate_base_date        | date                     |         | true     |                                                                                                                                                                                                                                                                                 |                                             |         |

## Viewpoints

| Name                   | Definition                                             |
| ---------------------- | ------------------------------------------------------ |
| [지출](viewpoint-3.md) | 지출, 지출 항목, 참여자별 부담 금액과 지출 임시저장본  |
| [정산](viewpoint-5.md) | 정산, 정산 대상 지출의 스냅숏과 송금 관계              |
| [알림](viewpoint-6.md) | 기기별 푸시 토큰, 알림 설정, 알림함과 푸시 영수증 확인 |

## Constraints

| Name                                      | Type        | Definition                                                              |
| ----------------------------------------- | ----------- | ----------------------------------------------------------------------- |
| fk_expense_trip_id                        | FOREIGN KEY | FOREIGN KEY (trip_id) REFERENCES trip(id)                               |
| fk_expense_created_by_trip_member_id      | FOREIGN KEY | FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)      |
| fk_expense_edit_lock_owner_trip_member_id | FOREIGN KEY | FOREIGN KEY (edit_lock_owner_trip_member_id) REFERENCES trip_member(id) |
| fk_expense_payer_trip_member_id           | FOREIGN KEY | FOREIGN KEY (payer_trip_member_id) REFERENCES trip_member(id)           |
| pk_expense                                | PRIMARY KEY | PRIMARY KEY (id)                                                        |
| uq_expense_idempotency_key                | UNIQUE      | UNIQUE (idempotency_key)                                                |
| fk_expense_settlement_id                  | FOREIGN KEY | FOREIGN KEY (settlement_id) REFERENCES settlement(id)                   |

## Indexes

| Name                       | Definition                                                                                     |
| -------------------------- | ---------------------------------------------------------------------------------------------- |
| pk_expense                 | CREATE UNIQUE INDEX pk_expense ON public.expense USING btree (id)                              |
| uq_expense_idempotency_key | CREATE UNIQUE INDEX uq_expense_idempotency_key ON public.expense USING btree (idempotency_key) |

## Relations

```mermaid
erDiagram

"public.expense_share_amount" }o--|| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.expense_item" }o--|| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.expense_item_member" }o--|| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.settlement_expense" }o--|| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.notification" }o--o| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.expense" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense" }o--|| "public.trip_member" : "FOREIGN KEY (payer_trip_member_id) REFERENCES trip_member(id)"
"public.expense" }o--|| "public.trip_member" : "FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)"
"public.expense" }o--o| "public.trip_member" : "FOREIGN KEY (edit_lock_owner_trip_member_id) REFERENCES trip_member(id)"
"public.expense" }o--o| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"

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
```

---

> Generated by [tbls](https://github.com/k1LoW/tbls)
