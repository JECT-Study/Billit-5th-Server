ALTER TABLE settlement
    ALTER COLUMN settlement_method DROP NOT NULL, /** NULL = 준비(DRAFT) 중이라 정산 방식을 아직 고르지 않음 **/
    ALTER COLUMN created_at DROP NOT NULL, /** 정산 발행(확정) 시각으로 씀 | NULL = 발행 전 **/
    DROP COLUMN issued_at, /** 발행 시각은 created_at에 기록 **/
    ADD COLUMN preparation_lock_owner_trip_member_id BIGINT, /** 준비를 시작한 관리자 → trip_member.id | NULL = 준비 잠금 없음 **/
    ADD COLUMN preparation_lock_token UUID, /** 준비 잠금 토큰 | NULL = 토큰 없음 | 준비 시작마다 새로 발급 **/
    ADD COLUMN deleted_at TIMESTAMPTZ; /** 만료되거나 정상 이탈한 준비 정산의 논리 삭제 시각 | NULL = 삭제되지 않음 **/

ALTER TABLE settlement
    ADD CONSTRAINT fk_settlement_preparation_lock_owner_trip_member_id
    FOREIGN KEY (preparation_lock_owner_trip_member_id) REFERENCES trip_member (id) ON UPDATE NO ACTION ON DELETE NO ACTION;
