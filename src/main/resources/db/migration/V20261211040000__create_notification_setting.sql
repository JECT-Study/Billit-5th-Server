CREATE TABLE notification_setting (
    member_id BIGINT NOT NULL, /** 설정의 회원 → member.id | 행이 없으면 세 설정 모두 켜짐 **/
    is_settlement_push_enabled BOOLEAN NOT NULL, /** 정산 요청과 정산 취소 알림의 푸시 수신 여부 **/
    is_received_push_enabled BOOLEAN NOT NULL, /** 수령 확인 알림의 푸시 수신 여부 **/
    is_expense_push_enabled BOOLEAN NOT NULL, /** 지출 등록 알림의 푸시 수신 여부 **/
    updated_at TIMESTAMPTZ NOT NULL, /** 설정을 마지막으로 바꾼 시각 **/
    CONSTRAINT pk_notification_setting PRIMARY KEY (member_id)
);

ALTER TABLE notification_setting
    ADD CONSTRAINT fk_notification_setting_member_id
    FOREIGN KEY (member_id) REFERENCES member (id) ON UPDATE NO ACTION ON DELETE NO ACTION;
