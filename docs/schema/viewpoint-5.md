# 정산

## Description

정산, 정산 대상 지출의 스냅숏, 정산 결과와 송금 관계

## Tables

### 정산

정산 업무가 소유하는 테이블

| Name                                                                  | Columns | Comment | Type       |
| --------------------------------------------------------------------- | ------- | ------- | ---------- |
| [public.settlement](public.settlement.md)                             | 13      |         | BASE TABLE |
| [public.settlement_expense](public.settlement_expense.md)             | 14      |         | BASE TABLE |
| [public.transfer](public.transfer.md)                                 | 10      |         | BASE TABLE |
| [public.settlement_expense_share](public.settlement_expense_share.md) | 5       |         | BASE TABLE |
| [public.settlement_total](public.settlement_total.md)                 | 5       |         | BASE TABLE |
| [public.settlement_balance](public.settlement_balance.md)             | 6       |         | BASE TABLE |

### 다른 업무

외래 키로 참조하는 다른 업무의 테이블

| Name                                        | Columns | Comment | Type       |
| ------------------------------------------- | ------- | ------- | ---------- |
| [public.trip](public.trip.md)               | 16      |         | BASE TABLE |
| [public.trip_member](public.trip_member.md) | 10      |         | BASE TABLE |
| [public.expense](public.expense.md)         | 25      |         | BASE TABLE |

## Relations

```mermaid
erDiagram

"public.trip_member" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.expense" }o--|| "public.trip_member" : "FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)"
"public.expense" }o--o| "public.trip_member" : "FOREIGN KEY (edit_lock_owner_trip_member_id) REFERENCES trip_member(id)"
"public.expense" }o--|| "public.trip_member" : "FOREIGN KEY (payer_trip_member_id) REFERENCES trip_member(id)"
"public.expense" }o--o| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.settlement" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.settlement" }o--o| "public.trip_member" : "FOREIGN KEY (preparation_lock_owner_trip_member_id) REFERENCES trip_member(id)"
"public.settlement_expense" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.settlement_expense" }o--|| "public.trip_member" : "FOREIGN KEY (payer_trip_member_id) REFERENCES trip_member(id)"
"public.settlement_expense" }o--|| "public.expense" : "FOREIGN KEY (expense_id) REFERENCES expense(id)"
"public.settlement_expense" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.transfer" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.transfer" }o--|| "public.trip_member" : "FOREIGN KEY (receiver_trip_member_id) REFERENCES trip_member(id)"
"public.transfer" }o--|| "public.trip_member" : "FOREIGN KEY (sender_trip_member_id) REFERENCES trip_member(id)"
"public.transfer" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.settlement_expense_share" }o--|| "public.trip_member" : "FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)"
"public.settlement_expense_share" }o--|| "public.settlement_expense" : "FOREIGN KEY (settlement_expense_id) REFERENCES settlement_expense(id)"
"public.settlement_total" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.settlement_balance" }o--|| "public.trip_member" : "FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)"
"public.settlement_balance" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"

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
"public.settlement_expense" {
  bigint id ""
  bigint settlement_id ""
  bigint trip_id ""
  bigint expense_id ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
  varchar_50_ name ""
  date paid_date ""
  payment_method payment_method ""
  bigint payer_trip_member_id ""
  character_3_ currency ""
  bigint amount ""
  numeric_24_12_ exchange_rate ""
  bigint krw_amount ""
}
"public.transfer" {
  bigint id ""
  bigint settlement_id ""
  bigint trip_id ""
  bigint sender_trip_member_id ""
  bigint receiver_trip_member_id ""
  character_3_ currency ""
  bigint amount ""
  timestamp_with_time_zone received_at ""
  timestamp_with_time_zone created_at ""
  timestamp_with_time_zone updated_at ""
}
"public.settlement_expense_share" {
  bigint id ""
  bigint settlement_expense_id ""
  bigint trip_member_id ""
  bigint amount ""
  bigint krw_amount ""
}
"public.settlement_total" {
  bigint id ""
  bigint settlement_id ""
  character_3_ currency ""
  bigint amount ""
  integer expense_count ""
}
"public.settlement_balance" {
  bigint id ""
  bigint settlement_id ""
  bigint trip_member_id ""
  character_3_ currency ""
  bigint paid_amount ""
  bigint share_amount ""
}
```

---

> Generated by [tbls](https://github.com/k1LoW/tbls)
