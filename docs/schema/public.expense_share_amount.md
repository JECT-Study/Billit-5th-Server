# public.expense_share_amount

## Columns

| Name           | Type                     | Default | Nullable | Parents                                     | Comment |
| -------------- | ------------------------ | ------- | -------- | ------------------------------------------- | ------- |
| id             | bigint                   |         | false    |                                             |         |
| expense_id     | bigint                   |         | false    | [public.expense](public.expense.md)         |         |
| trip_id        | bigint                   |         | false    | [public.trip](public.trip.md)               |         |
| trip_member_id | bigint                   |         | false    | [public.trip_member](public.trip_member.md) |         |
| amount         | bigint                   |         | false    |                                             |         |
| krw_amount     | bigint                   |         | false    |                                             |         |
| created_at     | timestamp with time zone |         | false    |                                             |         |
| updated_at     | timestamp with time zone |         | false    |                                             |         |

## Viewpoints

| Name                   | Definition                                            |
| ---------------------- | ----------------------------------------------------- |
| [지출](viewpoint-3.md) | 지출, 지출 항목, 참여자별 부담 금액과 지출 임시저장본 |

## Constraints

| Name                                              | Type        | Definition                                              |
| ------------------------------------------------- | ----------- | ------------------------------------------------------- |
| fk_expense_share_amount_trip_id                   | FOREIGN KEY | FOREIGN KEY (trip_id) REFERENCES trip(id)               |
| fk_expense_share_amount_trip_member_id            | FOREIGN KEY | FOREIGN KEY (trip_member_id) REFERENCES trip_member(id) |
| fk_expense_share_amount_expense_id                | FOREIGN KEY | FOREIGN KEY (expense_id) REFERENCES expense(id)         |
| pk_expense_share_amount                           | PRIMARY KEY | PRIMARY KEY (id)                                        |
| uq_expense_share_amount_expense_id_trip_member_id | UNIQUE      | UNIQUE (expense_id, trip_member_id)                     |

## Indexes

| Name                                              | Definition                                                                                                                                    |
| ------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- |
| pk_expense_share_amount                           | CREATE UNIQUE INDEX pk_expense_share_amount ON public.expense_share_amount USING btree (id)                                                   |
| uq_expense_share_amount_expense_id_trip_member_id | CREATE UNIQUE INDEX uq_expense_share_amount_expense_id_trip_member_id ON public.expense_share_amount USING btree (expense_id, trip_member_id) |
| idx_expense_share_amount_trip_member_id           | CREATE INDEX idx_expense_share_amount_trip_member_id ON public.expense_share_amount USING btree (trip_member_id)                              |

## Relations

```mermaid
erDiagram

"public.expense_share_amount" }o--|| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.expense_share_amount" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense_share_amount" }o--|| "public.trip_member" : "FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)"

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
