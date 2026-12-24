# public.trip_member

## Columns

| Name          | Type                     | Default | Nullable | Children                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            | Parents                           | Comment |
| ------------- | ------------------------ | ------- | -------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------- | ------- |
| id            | bigint                   |         | false    | [public.expense](public.expense.md) [public.expense_share_amount](public.expense_share_amount.md) [public.expense_item_member](public.expense_item_member.md) [public.manual_exchange_rate](public.manual_exchange_rate.md) [public.settlement](public.settlement.md) [public.settlement_expense](public.settlement_expense.md) [public.transfer](public.transfer.md) [public.settlement_expense_share](public.settlement_expense_share.md) [public.expense_draft](public.expense_draft.md) [public.notification](public.notification.md) [public.settlement_balance](public.settlement_balance.md) |                                   |         |
| trip_id       | bigint                   |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     | [public.trip](public.trip.md)     |         |
| member_id     | bigint                   |         | true     |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     | [public.member](public.member.md) |         |
| trip_nickname | varchar(10)              |         | true     |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |                                   |         |
| role          | trip_member_role         |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |                                   |         |
| joined_at     | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |                                   |         |
| created_at    | timestamp with time zone |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |                                   |         |
| updated_at    | timestamp with time zone |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |                                   |         |
| status        | trip_member_status       |         | false    |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |                                   |         |
| left_at       | timestamp with time zone |         | true     |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |                                   |         |

## Viewpoints

| Name                   | Definition                                             |
| ---------------------- | ------------------------------------------------------ |
| [여행](viewpoint-2.md) | 여행과 여행 참여자                                     |
| [지출](viewpoint-3.md) | 지출, 지출 항목, 참여자별 부담 금액과 지출 임시저장본  |
| [환율](viewpoint-4.md) | 수동 환율과 기준 환율                                  |
| [정산](viewpoint-5.md) | 정산, 정산 대상 지출의 스냅숏, 정산 결과와 송금 관계   |
| [알림](viewpoint-6.md) | 기기별 푸시 토큰, 알림 설정, 알림함과 푸시 영수증 확인 |

## Constraints

| Name                                 | Type        | Definition                                    |
| ------------------------------------ | ----------- | --------------------------------------------- |
| fk_trip_member_member_id             | FOREIGN KEY | FOREIGN KEY (member_id) REFERENCES member(id) |
| fk_trip_member_trip_id               | FOREIGN KEY | FOREIGN KEY (trip_id) REFERENCES trip(id)     |
| pk_trip_member                       | PRIMARY KEY | PRIMARY KEY (id)                              |
| uq_trip_member_trip_id_trip_nickname | UNIQUE      | UNIQUE (trip_id, trip_nickname)               |
| uq_trip_member_trip_id_member_id     | UNIQUE      | UNIQUE (trip_id, member_id)                   |

## Indexes

| Name                                 | Definition                                                                                                                            |
| ------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------- |
| pk_trip_member                       | CREATE UNIQUE INDEX pk_trip_member ON public.trip_member USING btree (id)                                                             |
| uq_trip_member_trip_id_trip_nickname | CREATE UNIQUE INDEX uq_trip_member_trip_id_trip_nickname ON public.trip_member USING btree (trip_id, trip_nickname)                   |
| uq_trip_member_trip_id_admin         | CREATE UNIQUE INDEX uq_trip_member_trip_id_admin ON public.trip_member USING btree (trip_id) WHERE (role = 'ADMIN'::trip_member_role) |
| uq_trip_member_trip_id_member_id     | CREATE UNIQUE INDEX uq_trip_member_trip_id_member_id ON public.trip_member USING btree (trip_id, member_id)                           |
| idx_trip_member_member_id_status     | CREATE INDEX idx_trip_member_member_id_status ON public.trip_member USING btree (member_id, status)                                   |

## Relations

```mermaid
erDiagram

"public.expense" }o--|| "public.trip_member" : "FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)"
"public.expense" }o--o| "public.trip_member" : "FOREIGN KEY (edit_lock_owner_trip_member_id) REFERENCES trip_member(id)"
"public.expense" }o--|| "public.trip_member" : "FOREIGN KEY (payer_trip_member_id) REFERENCES trip_member(id)"
"public.expense_share_amount" }o--|| "public.trip_member" : "FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)"
"public.expense_item_member" }o--|| "public.trip_member" : "FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)"
"public.manual_exchange_rate" }o--|| "public.trip_member" : "FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)"
"public.settlement" }o--o| "public.trip_member" : "FOREIGN KEY (preparation_lock_owner_trip_member_id) REFERENCES trip_member(id)"
"public.settlement_expense" }o--|| "public.trip_member" : "FOREIGN KEY (payer_trip_member_id) REFERENCES trip_member(id)"
"public.transfer" }o--|| "public.trip_member" : "FOREIGN KEY (receiver_trip_member_id) REFERENCES trip_member(id)"
"public.transfer" }o--|| "public.trip_member" : "FOREIGN KEY (sender_trip_member_id) REFERENCES trip_member(id)"
"public.settlement_expense_share" }o--|| "public.trip_member" : "FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)"
"public.expense_draft" }o--|| "public.trip_member" : "FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)"
"public.notification" }o--o| "public.trip_member" : "FOREIGN KEY (actor_trip_member_id) REFERENCES trip_member(id)"
"public.settlement_balance" }o--|| "public.trip_member" : "FOREIGN KEY (trip_member_id) REFERENCES trip_member(id)"
"public.trip_member" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.trip_member" }o--o| "public.member" : "FOREIGN KEY (member_id) REFERENCES member(id)"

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
"public.expense_item_member" {
  bigint id ""
  bigint expense_item_id FK ""
  bigint expense_id FK ""
  bigint trip_member_id FK ""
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
"public.settlement_expense_share" {
  bigint id ""
  bigint settlement_expense_id FK ""
  bigint trip_member_id FK ""
  bigint amount ""
  bigint krw_amount ""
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
```

---

> Generated by [tbls](https://github.com/k1LoW/tbls)
