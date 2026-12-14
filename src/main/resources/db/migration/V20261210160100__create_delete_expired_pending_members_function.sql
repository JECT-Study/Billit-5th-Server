/**
 * 가입을 마치지 않은 가입 중 회원 행의 주기 삭제 | pg_cron 작업이 호출 | 등록은 migration에 넣지 않고 환경별로 DB 관리자가 함
 * retention = 마지막 가입 전용 토큰 발급 시각부터 지나야 하는 시간 | 가입 전용 토큰 유효 기간(30분) 이하이면 유효한 토큰이 남은 회원을 지울 수 있어 거절
 * retention 검사 = 계산한 기준 시각으로 비교 | 달이나 일이 섞인 INTERVAL은 INTERVAL끼리의 비교 값(1달 = 30일)과 실제 날짜 계산이 달라 기준 시각이 30분 안쪽이나 미래가 될 수 있음
 * 기준 시각 = DB의 now() | 발급 시각은 서버 시계로 기록하므로 retention은 30분에 서버와 DB의 시계 차이를 넘는 여유를 더해 정함 | 30분 하한은 잘못된 값을 막는 용도
 * 반환값 = 지운 회원 수 | 로그의 cutoff = 서버 로그와 같은 UTC ISO 8601 형식(공백 없음)
 * 잠금 = 대상 회원 행을 FOR UPDATE로 먼저 잠금 | 가입 완료나 토큰 재발급이 먼저 바꾸는 중이면 그 커밋을 기다린 뒤 조건을 다시 확인해 대상에서 뺌
 * 참조 행 = apple_refresh_token만 함께 지움 | 가입 중 회원에게 있을 수 없는 auth_session, login_history, member_consent, trip_member가 남아 있으면 외래 키 위반으로 전체 실패
 **/
CREATE FUNCTION delete_expired_pending_members(retention INTERVAL)
    RETURNS INTEGER
    LANGUAGE plpgsql
AS $$
DECLARE
    cutoff TIMESTAMPTZ;
    target_member_ids BIGINT[];
    deleted_count INTEGER;
BEGIN
    cutoff := now() - retention;
    IF cutoff IS NULL OR cutoff >= now() - INTERVAL '30 minutes' THEN
        RAISE EXCEPTION 'retention must be longer than the registration token lifetime (30 minutes): %', retention
            USING ERRCODE = 'invalid_parameter_value';
    END IF;

    SELECT COALESCE(array_agg(target.id), ARRAY[]::BIGINT[])
    INTO target_member_ids
    FROM (
        SELECT id
        FROM member
        WHERE status = 'PENDING'
          AND registration_token_issued_at <= cutoff
        ORDER BY id
        FOR UPDATE
    ) AS target;

    DELETE FROM apple_refresh_token
    WHERE member_id = ANY (target_member_ids);

    DELETE FROM member
    WHERE id = ANY (target_member_ids);
    GET DIAGNOSTICS deleted_count = ROW_COUNT;

    RAISE LOG 'event=pending_member_expired_deleted deletedCount=% cutoff=%',
        deleted_count, to_char(cutoff AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"');
    RETURN deleted_count;
END;
$$;
