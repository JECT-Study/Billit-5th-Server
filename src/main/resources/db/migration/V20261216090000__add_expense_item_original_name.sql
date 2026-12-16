-- 지출 품목의 영수증 원문 이름을 옮긴 이름(name)과 함께 저장한다. 기존 품목은 NULL로 둔다.
ALTER TABLE expense_item
    ADD COLUMN original_name VARCHAR(100); /** 영수증의 품목 원문 이름 | NULL = 입력 없음 **/
