-- 가입을 마치지 않은 가입 중 회원 행을 주기적으로 지울 때 생성 시각이 아니라 마지막 가입 전용 토큰 발급 시각을 기준으로 삼는다.
ALTER TABLE member
    ADD COLUMN registration_token_issued_at TIMESTAMPTZ; /** 마지막 가입 전용 토큰 발급 시각 | NULL = 발급 시각을 기록하지 않은 행 → 주기 삭제 대상 아님 **/

/** 기존 가입 중 행 보정 | 마지막 발급 시각을 알 수 없어 적용 시각으로 채움 → 적용 전에 발급한 가입 전용 토큰이 모두 만료된 뒤에 삭제 대상이 됨 **/
UPDATE member
SET registration_token_issued_at = now()
WHERE status = 'PENDING';
