/** 가입 선택 정보(성별, 총무 여부, 정산 시 번거로운 점) 수집 폐기 | 저장된 응답도 함께 삭제 **/
DROP TABLE member_pain_point;

ALTER TABLE member
    DROP COLUMN gender,
    DROP COLUMN is_treasurer;

DROP TYPE pain_point;
DROP TYPE gender;
