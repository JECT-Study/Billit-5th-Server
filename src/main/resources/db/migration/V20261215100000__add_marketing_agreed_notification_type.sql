-- 새 enum 값은 추가한 트랜잭션 안에서 쓸 수 없으므로 이 값을 쓰는 제약은 다음 migration에서 바꾼다.
ALTER TYPE notification_type ADD VALUE IF NOT EXISTS 'MARKETING_AGREED'; /** MARKETING_AGREED = 마케팅 수신 동의 **/
