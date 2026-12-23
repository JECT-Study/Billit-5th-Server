# 지출

## Description

지출, 지출 항목, 참여자별 부담 금액과 지출 임시저장본

## Tables

### 지출

지출 업무가 소유하는 테이블

| Name                                                          | Columns | Comment | Type       |
| ------------------------------------------------------------- | ------- | ------- | ---------- |
| [public.expense](public.expense.md)                           | 25      |         | BASE TABLE |
| [public.expense_share_amount](public.expense_share_amount.md) | 8       |         | BASE TABLE |
| [public.expense_item](public.expense_item.md)                 | 9       |         | BASE TABLE |
| [public.expense_item_member](public.expense_item_member.md)   | 6       |         | BASE TABLE |
| [public.expense_draft](public.expense_draft.md)               | 20      |         | BASE TABLE |

### 다른 업무

외래 키로 참조하는 다른 업무의 테이블

| Name                                        | Columns | Comment | Type       |
| ------------------------------------------- | ------- | ------- | ---------- |
| [public.trip](public.trip.md)               | 16      |         | BASE TABLE |
| [public.trip_member](public.trip_member.md) | 10      |         | BASE TABLE |
| [public.settlement](public.settlement.md)   | 13      |         | BASE TABLE |

## Relations

```mermaid
erDiagram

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
"public.settlement" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.settlement" }o--o| "public.trip_member" : "FOREIGN KEY (preparation_lock_owner_trip_member_id) REFERENCES trip_member(id)"
"public.expense_draft" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense_draft" }o--|| "public.trip_member" : "FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)"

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
"public.expense_share_amount" {
  bigint id ""
  bigint expense_id ""
  bigint trip_id ""
  bigint trip_member_id ""
  bigint amount ""
  bigint krw_amount ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.expense_item" {
  bigint id ""
  bigint expense_id ""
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
  bigint expense_item_id ""
  bigint expense_id ""
  bigint trip_member_id ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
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
"public.expense_draft" {
  bigint id ""
  bigint trip_id ""
  bigint created_by_trip_member_id ""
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
```

---

> Generated by [tbls](https://github.com/k1LoW/tbls)
