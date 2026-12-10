-- 한 번의 탈퇴에서 고른 사유 행을 묶어 탈퇴 건수를 셀 수 있게 한다. 기존 행은 어느 행끼리 같은 탈퇴인지 알 수 없어 행마다 다른 값을 넣는다.
ALTER TABLE withdrawal_reason ADD COLUMN withdrawal_id UUID;
UPDATE withdrawal_reason SET withdrawal_id = gen_random_uuid();
ALTER TABLE withdrawal_reason
    ALTER COLUMN withdrawal_id SET NOT NULL; /** 탈퇴 단위 ID | 한 번의 탈퇴에서 고른 사유 행에 같은 무작위 UUID, 회원 ID나 탈퇴 시각에서 만들지 않음 **/
