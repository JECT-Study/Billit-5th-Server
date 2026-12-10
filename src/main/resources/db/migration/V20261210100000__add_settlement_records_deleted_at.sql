-- 탈퇴 회원의 정산서 스냅샷이나 송금 관계를 지운 정산을 조회에서 구분할 수 있게 처음 지운 시각을 남긴다.
ALTER TABLE settlement
    ADD COLUMN records_deleted_at TIMESTAMPTZ; /** 탈퇴 회원의 정산서 스냅샷이나 송금 관계를 처음 삭제한 시각 | NULL이면 삭제한 기록이 없는 정산 **/
