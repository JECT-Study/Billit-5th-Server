package com.ject.module.member.usecase.port

/** 프로필 이미지 파일을 비공개 저장소에 두고 임시 접근 주소를 만듭니다. 저장소를 쓸 수 없으면 503 `COMMON_SERVICE_UNAVAILABLE`로 실패합니다. */
interface ProfileImageStoragePort {
    /** [image]를 [key]에 저장합니다. 저장하지 못하면 예외를 던집니다. */
    fun upload(
        key: String,
        image: ByteArray,
        mediaType: String,
    )

    /** [key]의 이미지를 1시간 동안 열 수 있는 주소를 만듭니다. */
    fun createDownloadUrl(key: String): String

    /** [key]의 이미지를 지웁니다. 지우지 못해도 WARN 로그만 남기고 예외를 던지지 않습니다. */
    fun delete(key: String)
}
