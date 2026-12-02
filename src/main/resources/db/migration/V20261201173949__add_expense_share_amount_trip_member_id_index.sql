/** 여행 목록과 상세의 누적 부담액 합산 | trip_member_id로 참여자의 부담액 행을 찾음 **/
CREATE INDEX idx_expense_share_amount_trip_member_id
    ON expense_share_amount (trip_member_id);
