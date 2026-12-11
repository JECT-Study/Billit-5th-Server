# public.expense_draft

## Columns

| Name                      | Type                     | Default | Nullable | Parents                                     | Comment |
| ------------------------- | ------------------------ | ------- | -------- | ------------------------------------------- | ------- |
| id                        | bigint                   |         | false    |                                             |         |
| trip_id                   | bigint                   |         | false    | [public.trip](public.trip.md)               |         |
| created_by_trip_member_id | bigint                   |         | false    | [public.trip_member](public.trip_member.md) |         |
| idempotency_key           | uuid                     |         | false    |                                             |         |
| name                      | varchar(50)              |         | false    |                                             |         |
| split_type                | split_type               |         | false    |                                             |         |
| currency                  | character(3)             |         | true     |                                             |         |
| paid_date                 | date                     |         | true     |                                             |         |
| payment_method            | payment_method           |         | true     |                                             |         |
| payer_trip_member_id      | bigint                   |         | true     |                                             |         |
| amount                    | numeric(12,2)            |         | true     |                                             |         |
| discount_amount           | numeric(12,2)            |         | true     |                                             |         |
| exchange_rate             | numeric(24,12)           |         | true     |                                             |         |
| exchange_rate_source      | rate_source              |         | true     |                                             |         |
| exchange_rate_provider    | varchar(50)              |         | true     |                                             |         |
| exchange_rate_base_date   | date                     |         | true     |                                             |         |
| trip_member_ids           | jsonb                    |         | false    |                                             |         |
| items                     | jsonb                    |         | false    |                                             |         |
| created_at                | timestamp with time zone |         | false    |                                             |         |
| updated_at                | timestamp with time zone |         | false    |                                             |         |

## Viewpoints

| Name                   | Definition                                            |
| ---------------------- | ----------------------------------------------------- |
| [지출](viewpoint-3.md) | 지출, 지출 항목, 참여자별 부담 금액과 지출 임시저장본 |

## Constraints

| Name                                       | Type        | Definition                                                         |
| ------------------------------------------ | ----------- | ------------------------------------------------------------------ |
| fk_expense_draft_trip_id                   | FOREIGN KEY | FOREIGN KEY (trip_id) REFERENCES trip(id)                          |
| fk_expense_draft_created_by_trip_member_id | FOREIGN KEY | FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id) |
| pk_expense_draft                           | PRIMARY KEY | PRIMARY KEY (id)                                                   |
| uq_expense_draft_idempotency_key           | UNIQUE      | UNIQUE (idempotency_key)                                           |

## Indexes

| Name                                        | Definition                                                                                                               |
| ------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------ |
| pk_expense_draft                            | CREATE UNIQUE INDEX pk_expense_draft ON public.expense_draft USING btree (id)                                            |
| uq_expense_draft_idempotency_key            | CREATE UNIQUE INDEX uq_expense_draft_idempotency_key ON public.expense_draft USING btree (idempotency_key)               |
| idx_expense_draft_trip_id                   | CREATE INDEX idx_expense_draft_trip_id ON public.expense_draft USING btree (trip_id)                                     |
| idx_expense_draft_created_by_trip_member_id | CREATE INDEX idx_expense_draft_created_by_trip_member_id ON public.expense_draft USING btree (created_by_trip_member_id) |

## Relations

```mermaid
erDiagram

"public.expense_draft" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense_draft" }o--|| "public.trip_member" : "FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)"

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
