# public.settlement

## Columns

| Name                                  | Type                     | Default | Nullable | Children                                                                                                                                                                                                                                                                                          | Parents                                     | Comment |
| ------------------------------------- | ------------------------ | ------- | -------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------- | ------- |
| id                                    | bigint                   |         | false    | [public.expense](public.expense.md) [public.settlement_expense](public.settlement_expense.md) [public.transfer](public.transfer.md) [public.notification](public.notification.md) [public.settlement_total](public.settlement_total.md) [public.settlement_balance](public.settlement_balance.md) |                                             |         |
| trip_id                               | bigint                   |         | false    |                                                                                                                                                                                                                                                                                                   | [public.trip](public.trip.md)               |         |
| settlement_method                     | settlement_method        |         | true     |                                                                                                                                                                                                                                                                                                   |                                             |         |
| settlement_currency                   | character(3)             |         | true     |                                                                                                                                                                                                                                                                                                   |                                             |         |
| status                                | settlement_status        |         | false    |                                                                                                                                                                                                                                                                                                   |                                             |         |
| preparation_lock_expires_at           | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                   |                                             |         |
| created_at                            | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                   |                                             |         |
| updated_at                            | timestamp with time zone |         | false    |                                                                                                                                                                                                                                                                                                   |                                             |         |
| preparation_lock_owner_trip_member_id | bigint                   |         | true     |                                                                                                                                                                                                                                                                                                   | [public.trip_member](public.trip_member.md) |         |
| preparation_lock_token                | uuid                     |         | true     |                                                                                                                                                                                                                                                                                                   |                                             |         |
| deleted_at                            | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                   |                                             |         |
| canceled_at                           | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                   |                                             |         |
| records_deleted_at                    | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                   |                                             |         |

## Viewpoints

| Name                   | Definition                                             |
| ---------------------- | ------------------------------------------------------ |
| [지출](viewpoint-3.md) | 지출, 지출 항목, 참여자별 부담 금액과 지출 임시저장본  |
| [정산](viewpoint-5.md) | 정산, 정산 대상 지출의 스냅숏, 정산 결과와 송금 관계   |
| [알림](viewpoint-6.md) | 기기별 푸시 토큰, 알림 설정, 알림함과 푸시 영수증 확인 |

## Constraints

| Name                                                | Type        | Definition                                                                     |
| --------------------------------------------------- | ----------- | ------------------------------------------------------------------------------ |
| fk_settlement_trip_id                               | FOREIGN KEY | FOREIGN KEY (trip_id) REFERENCES trip(id)                                      |
| fk_settlement_preparation_lock_owner_trip_member_id | FOREIGN KEY | FOREIGN KEY (preparation_lock_owner_trip_member_id) REFERENCES trip_member(id) |
| pk_settlement                                       | PRIMARY KEY | PRIMARY KEY (id)                                                               |

## Indexes

| Name          | Definition                                                              |
| ------------- | ----------------------------------------------------------------------- |
| pk_settlement | CREATE UNIQUE INDEX pk_settlement ON public.settlement USING btree (id) |

## Relations

```mermaid
erDiagram

"public.expense" }o--o| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.settlement_expense" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.transfer" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.notification" }o--o| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.settlement_total" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.settlement_balance" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.settlement" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.settlement" }o--o| "public.trip_member" : "FOREIGN KEY (preparation_lock_owner_trip_member_id) REFERENCES trip_member(id)"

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
```

---

> Generated by [tbls](https://github.com/k1LoW/tbls)
