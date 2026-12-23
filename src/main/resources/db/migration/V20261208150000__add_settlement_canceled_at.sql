-- updated_at은 행을 바꿀 때마다 갱신하므로 발행 정산을 취소한 시각을 따로 남긴다.
ALTER TABLE settlement
    ADD COLUMN canceled_at TIMESTAMPTZ; /** 발행 정산을 취소한 시각 | NULL이면 취소하지 않은 정산 **/
