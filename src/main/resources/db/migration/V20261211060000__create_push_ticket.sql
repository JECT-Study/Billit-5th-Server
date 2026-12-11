CREATE TABLE push_ticket (
    id VARCHAR(64) NOT NULL, /** Expo가 발송 요청에 돌려준 티켓 ID **/
    push_token VARCHAR(255) NOT NULL, /** 티켓을 받은 푸시 토큰 | push_device가 지워져도 영수증을 확인하도록 FK를 두지 않음 **/
    created_at TIMESTAMPTZ NOT NULL, /** 발송을 요청한 시각 | 영수증을 확인하거나 24시간이 지나면 행을 지움 **/
    CONSTRAINT pk_push_ticket PRIMARY KEY (id)
);

/** 영수증을 확인할 티켓과 24시간이 지난 티켓 조회 **/
CREATE INDEX idx_push_ticket_created_at
    ON push_ticket (created_at);
