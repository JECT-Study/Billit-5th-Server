-- 탈퇴 사유를 회원에 이어 붙일 수 없도록 저장 시각은 날짜만 남기고, 저장 순서가 드러나는 일련번호를 무작위 ID로 바꾼다.
ALTER TABLE withdrawal_reason RENAME COLUMN created_at TO withdrawn_on;
ALTER TABLE withdrawal_reason
    ALTER COLUMN withdrawn_on TYPE DATE USING (withdrawn_on AT TIME ZONE 'Asia/Seoul')::date; /** 탈퇴 날짜(한국 시간) | 회원과 연결하지 않도록 시각은 저장 안 함 **/
ALTER TABLE withdrawal_reason ALTER COLUMN id DROP IDENTITY;
ALTER TABLE withdrawal_reason
    ALTER COLUMN id TYPE UUID USING gen_random_uuid(); /** 익명 탈퇴 사유 ID | 저장 순서가 드러나지 않게 무작위 UUID, 회원 ID 저장 안 함 **/
