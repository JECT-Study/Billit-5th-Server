/** 기준 환율을 고시 기준일의 행으로만 저장 | 휴일에 이전 고시값을 복사한 행과 수집 기록 테이블 폐기 **/
DELETE FROM reference_exchange_rate
WHERE rate_date <> base_date;

ALTER TABLE reference_exchange_rate
    DROP COLUMN rate_date;

ALTER TABLE reference_exchange_rate
    ADD CONSTRAINT uq_reference_exchange_rate_provider_currency_base_date UNIQUE (provider, currency, base_date);

DROP TABLE reference_exchange_rate_collection;
