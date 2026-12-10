-- 만료되는 접근 URL 대신 오브젝트 스토리지의 객체 키를 저장하고, 조회할 때마다 임시 다운로드 URL을 만든다.
ALTER TABLE member
    ADD COLUMN profile_image_key VARCHAR(255); /** 프로필 이미지의 오브젝트 스토리지 객체 키 | NULL = 프로필 이미지 미등록 **/
