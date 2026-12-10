# public.manual_exchange_rate

## Columns

| Name                      | Type                     | Default | Nullable | Parents                                     | Comment |
| ------------------------- | ------------------------ | ------- | -------- | ------------------------------------------- | ------- |
| id                        | bigint                   |         | false    |                                             |         |
| trip_id                   | bigint                   |         | false    | [public.trip](public.trip.md)               |         |
| currency                  | character(3)             |         | false    |                                             |         |
| rate                      | numeric(24,12)           |         | false    |                                             |         |
| exchange_date             | date                     |         | false    |                                             |         |
| exchange_method           | exchange_method          |         | false    |                                             |         |
| created_by_trip_member_id | bigint                   |         | false    | [public.trip_member](public.trip_member.md) |         |
| created_at                | timestamp with time zone |         | false    |                                             |         |
| updated_at                | timestamp with time zone |         | false    |                                             |         |

## Viewpoints

| Name                   | Definition                 |
| ---------------------- | -------------------------- |
| [환율](viewpoint-4.md) | 수동 환율과 기준 환율 수집 |

## Constraints

| Name                                              | Type        | Definition                                                                                  |
| ------------------------------------------------- | ----------- | ------------------------------------------------------------------------------------------- |
| fk_manual_exchange_rate_trip_id                   | FOREIGN KEY | FOREIGN KEY (trip_id) REFERENCES trip(id)                                                   |
| fk_manual_exchange_rate_created_by_trip_member_id | FOREIGN KEY | FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)                          |
| pk_manual_exchange_rate                           | PRIMARY KEY | PRIMARY KEY (id)                                                                            |
| uq_manual_exchange_rate_record                    | UNIQUE      | UNIQUE (trip_id, created_by_trip_member_id, currency, exchange_date, exchange_method, rate) |

## Indexes

| Name                           | Definition                                                                                                                                                                         |
| ------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| pk_manual_exchange_rate        | CREATE UNIQUE INDEX pk_manual_exchange_rate ON public.manual_exchange_rate USING btree (id)                                                                                        |
| uq_manual_exchange_rate_record | CREATE UNIQUE INDEX uq_manual_exchange_rate_record ON public.manual_exchange_rate USING btree (trip_id, created_by_trip_member_id, currency, exchange_date, exchange_method, rate) |

## Relations

```mermaid
erDiagram

"public.manual_exchange_rate" }o--|| "public.trip" : "FOREIGN KEY (trip_id) REFERENCES trip(id)"
"public.manual_exchange_rate" }o--|| "public.trip_member" : "FOREIGN KEY (created_by_trip_member_id) REFERENCES trip_member(id)"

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
