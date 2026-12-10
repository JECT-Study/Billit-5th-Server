-- 탈퇴 사유의 저장 시각과 member.withdrawn_at을 맞춰 회원을 알아낼 수 없도록 날짜만 남긴다.
ALTER TABLE withdrawal_reason RENAME COLUMN created_at TO withdrawn_on;
ALTER TABLE withdrawal_reason
    ALTER COLUMN withdrawn_on TYPE DATE USING (withdrawn_on AT TIME ZONE 'Asia/Seoul')::date; /** 탈퇴 날짜(한국 시간) | 회원과 연결하지 않도록 시각은 저장 안 함 **/
