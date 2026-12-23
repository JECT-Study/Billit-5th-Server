-- 마케팅 수신 동의 알림은 여행과 정산에 관계없이 회원 본인에게 보낸다.
ALTER TABLE notification
    ALTER COLUMN trip_id DROP NOT NULL; /** 알림이 생긴 여행 → trip.id | 마케팅 수신 동의이면 NULL **/

ALTER TABLE notification
    DROP CONSTRAINT ck_notification_settlement_id;

ALTER TABLE notification
    ADD CONSTRAINT ck_notification_settlement_id
    CHECK ((type IN ('EXPENSE_CREATED', 'MARKETING_AGREED')) = (settlement_id IS NULL));

ALTER TABLE notification
    ADD CONSTRAINT ck_notification_trip_id
    CHECK ((type = 'MARKETING_AGREED') = (trip_id IS NULL));
