# public.expense_item_member

## Columns

| Name            | Type                     | Default | Nullable | Parents                                       | Comment |
| --------------- | ------------------------ | ------- | -------- | --------------------------------------------- | ------- |
| id              | bigint                   |         | false    |                                               |         |
| expense_item_id | bigint                   |         | false    | [public.expense_item](public.expense_item.md) |         |
| expense_id      | bigint                   |         | false    | [public.expense](public.expense.md)           |         |
| trip_member_id  | bigint                   |         | false    | [public.trip_member](public.trip_member.md)   |         |
| created_at      | timestamp with time zone |         | false    |                                               |         |
| updated_at      | timestamp with time zone |         | false    |                                               |         |

## Viewpoints

| Name                   | Definition                                            |
| ---------------------- | ----------------------------------------------------- |
| [지출](viewpoint-3.md) | 지출, 지출 항목, 참여자별 부담 금액과 지출 임시저장본 |

## Constraints

| Name                                                  | Type        | Definition                                                |
| ----------------------------------------------------- | ----------- | --------------------------------------------------------- |
| fk_expense_item_member_trip_member_id                 | FOREIGN KEY | FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)   |
| fk_expense_item_member_expense_id                     | FOREIGN KEY | FOREIGN KEY (expense_id) REFERENCES expense(id)           |
| fk_expense_item_member_expense_item_id                | FOREIGN KEY | FOREIGN KEY (expense_item_id) REFERENCES expense_item(id) |
| pk_expense_item_member                                | PRIMARY KEY | PRIMARY KEY (id)                                          |
| uq_expense_item_member_expense_item_id_trip_member_id | UNIQUE      | UNIQUE (expense_item_id, trip_member_id)                  |

## Indexes

| Name                                                  | Definition                                                                                                                                            |
| ----------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------- |
| pk_expense_item_member                                | CREATE UNIQUE INDEX pk_expense_item_member ON public.expense_item_member USING btree (id)                                                             |
| uq_expense_item_member_expense_item_id_trip_member_id | CREATE UNIQUE INDEX uq_expense_item_member_expense_item_id_trip_member_id ON public.expense_item_member USING btree (expense_item_id, trip_member_id) |

## Relations

```mermaid
erDiagram

"public.expense_item_member" }o--|| "public.expense_item" : "FOREIGN KEY (expense_item_id) REFERENCES expense_item(id)"
"public.expense_item_member" }o--|| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.expense_item_member" }o--|| "public.trip_member" : "FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)"

"public.expense_item_member" {
  bigint id ""
  bigint expense_item_id FK ""
  bigint expense_id FK ""
  bigint trip_member_id FK ""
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
