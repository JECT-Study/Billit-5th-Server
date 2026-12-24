# public.transfer

## Columns

| Name                    | Type                     | Default | Nullable | Parents                                     | Comment |
| ----------------------- | ------------------------ | ------- | -------- | ------------------------------------------- | ------- |
| id                      | bigint                   |         | false    |                                             |         |
| settlement_id           | bigint                   |         | false    | [public.settlement](public.settlement.md)   |         |
| trip_id                 | bigint                   |         | false    | [public.trip](public.trip.md)               |         |
| sender_trip_member_id   | bigint                   |         | false    | [public.trip_member](public.trip_member.md) |         |
| receiver_trip_member_id | bigint                   |         | false    | [public.trip_member](public.trip_member.md) |         |
| currency                | character(3)             |         | false    |                                             |         |
| amount                  | bigint                   |         | false    |                                             |         |
| received_at             | timestamp with time zone |         | true     |                                             |         |
| created_at              | timestamp with time zone |         | false    |                                             |         |
| updated_at              | timestamp with time zone |         | false    |                                             |         |

## Viewpoints

| Name                   | Definition                                           |
| ---------------------- | ---------------------------------------------------- |
| [정산](viewpoint-5.md) | 정산, 정산 대상 지출의 스냅숏, 정산 결과와 송금 관계 |

## Constraints

| Name                                | Type        | Definition                                                       |
| ----------------------------------- | ----------- | ---------------------------------------------------------------- |
| fk_transfer_trip_id                 | FOREIGN KEY | FOREIGN KEY (trip_id) REFERENCES trip(id)                        |
| fk_transfer_receiver_trip_member_id | FOREIGN KEY | FOREIGN KEY (receiver_trip_member_id) REFERENCES trip_member(id) |
| fk_transfer_sender_trip_member_id   | FOREIGN KEY | FOREIGN KEY (sender_trip_member_id) REFERENCES trip_member(id)   |
| fk_transfer_settlement_id           | FOREIGN KEY | FOREIGN KEY (settlement_id) REFERENCES settlement(id)            |
| pk_transfer                         | PRIMARY KEY | PRIMARY KEY (id)                                                 |

## Indexes

| Name        | Definition                                                          |
| ----------- | ------------------------------------------------------------------- |
| pk_transfer | CREATE UNIQUE INDEX pk_transfer ON public.transfer USING btree (id) |

## Relations

```mermaid
erDiagram

"public.transfer" }o--|| "public.settlement" : "FOREIGN KEY (settlement_id) REFERENCES settlement(id)"
"public.transfer" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.transfer" }o--|| "public.trip_member" : "FOREIGN KEY (sender_trip_member_id) REFERENCES trip_member(id)"
"public.transfer" }o--|| "public.trip_member" : "FOREIGN KEY (receiver_trip_member_id) REFERENCES trip_member(id)"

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
