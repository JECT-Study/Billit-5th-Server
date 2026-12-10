-- 탈퇴 회원이 결제한 지출을 지운 여행을 지출 목록에서 구분할 수 있게 처음 지운 시각을 남긴다.
ALTER TABLE trip
    ADD COLUMN records_deleted_at TIMESTAMPTZ; /** 탈퇴 회원이 결제한 지출을 처음 삭제한 시각 | NULL이면 삭제한 지출이 없는 여행 **/
