# public.settlement_expense

## Columns

| Name                 | Type                     | Default | Nullable | Children                                                              | Parents                                     | Comment |
| -------------------- | ------------------------ | ------- | -------- | --------------------------------------------------------------------- | ------------------------------------------- | ------- |
| id                   | bigint                   |         | false    | [public.settlement_expense_share](public.settlement_expense_share.md) |                                             |         |
| settlement_id        | bigint                   |         | false    |                                                                       | [public.settlement](public.settlement.md)   |         |
| trip_id              | bigint                   |         | false    |                                                                       | [public.trip](public.trip.md)               |         |
| expense_id           | bigint                   |         | false    |                                                                       | [public.expense](public.expense.md)         |         |
| created_at           | timestamp with time zone |         | false    |                                                                       |                                             |         |
| updated_at           | timestamp with time zone |         | false    |                                                                       |                                             |         |
| name                 | varchar(50)              |         | false    |                                                                       |                                             |         |
| paid_date            | date                     |         | false    |                                                                       |                                             |         |
| payment_method       | payment_method           |         | false    |                                                                       |                                             |         |
| payer_trip_member_id | bigint                   |         | false    |                                                                       | [public.trip_member](public.trip_member.md) |         |
| currency             | character(3)             |         | false    |                                                                       |                                             |         |
| amount               | bigint                   |         | false    |                                                                       |                                             |         |
| exchange_rate        | numeric(24,12)           |         | false    |                                                                       |                                             |         |
| krw_amount           | bigint                   |         | false    |                                                                       |                                             |         |

## Viewpoints

| Name                   | Definition                                           |
| ---------------------- | ---------------------------------------------------- |
| [정산](viewpoint-5.md) | 정산, 정산 대상 지출의 스냅숏, 정산 결과와 송금 관계 |

## Constraints

| Name                                           | Type        | Definition                                                    |
| ---------------------------------------------- | ----------- | ------------------------------------------------------------- |
| fk_settlement_expense_trip_id                  | FOREIGN KEY | FOREIGN KEY (trip_id) REFERENCES trip(id)                     |
| fk_settlement_expense_payer_trip_member_id     | FOREIGN KEY | FOREIGN KEY (payer_trip_member_id) REFERENCES trip_member(id) |
| fk_settlement_expense_expense_id               | FOREIGN KEY | FOREIGN KEY (expense_id) REFERENCES expense(id)               |
| fk_settlement_expense_settlement_id            | FOREIGN KEY | FOREIGN KEY (settlement_id) REFERENCES settlement(id)         |
| pk_settlement_expense                          | PRIMARY KEY | PRIMARY KEY (id)                                              |
| uq_settlement_expense_settlement_id_expense_id | UNIQUE      | UNIQUE (settlement_id, expense_id)                            |

## Indexes

| Name                                           | Definition                                                                                                                              |
| ---------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------- |
| pk_settlement_expense                          | CREATE UNIQUE INDEX pk_settlement_expense ON public.settlement_expense USING btree (id)                                                 |
| uq_settlement_expense_settlement_id_expense_id | CREATE UNIQUE INDEX uq_settlement_expense_settlement_id_expense_id ON public.settlement_expense USING btree (settlement_id, expense_id) |

## Relations

```mermaid
erDiagram

"public.settlement_expense_share" }o--|| "public.settlement_expense" : "FOREIGN KEY (settlement_expense_id) REFERENCES settlement_expense(id)"
"public.settlement_expense" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.settlement_expense" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.settlement_expense" }o--|| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.settlement_expense" }o--|| "public.trip_member" : "FOREIGN KEY (payer_trip_member_id) REFERENCES trip_member(id)"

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
"public.settlement_expense_share" {
  bigint id ""
  bigint settlement_expense_id FK ""
  bigint trip_member_id FK ""
  bigint amount ""
  bigint krw_amount ""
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
