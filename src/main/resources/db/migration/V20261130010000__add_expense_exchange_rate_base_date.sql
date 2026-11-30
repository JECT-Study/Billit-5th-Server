ALTER TABLE expense
    ADD COLUMN exchange_rate_base_date DATE; /** 자동 환율의 실제 기준일 | 결제일과 다를 수 있음 | NULL = 직접 입력 또는 원화 결제 **/
