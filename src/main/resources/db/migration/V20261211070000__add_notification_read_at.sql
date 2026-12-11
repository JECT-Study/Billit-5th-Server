-- 알림함에서 읽은 알림과 읽지 않은 알림을 구분하고 읽지 않은 알림을 센다.
ALTER TABLE notification
    ADD COLUMN read_at TIMESTAMPTZ; /** 회원이 알림을 읽은 시각 | NULL이면 읽지 않은 알림 **/
