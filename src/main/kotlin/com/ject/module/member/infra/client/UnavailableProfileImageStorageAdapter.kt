package com.ject.module.member.infra.client

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.member.usecase.port.ProfileImageStoragePort

/** 오브젝트 스토리지를 끈(`app.storage.enabled=false`) 환경에서 씁니다. 저장소를 호출하지 않고 503 `COMMON_SERVICE_UNAVAILABLE`로 실패합니다. */
class UnavailableProfileImageStorageAdapter : ProfileImageStoragePort {
    override fun upload(
        key: String,
        image: ByteArray,
        mediaType: String,
    ): Unit = throw BusinessException(CommonErrorCode.SERVICE_UNAVAILABLE)

    override fun createDownloadUrl(key: String): String = throw BusinessException(CommonErrorCode.SERVICE_UNAVAILABLE)

    /** 이 환경에서는 저장한 이미지가 없으므로 지울 것도 없습니다. */
    override fun delete(key: String) = Unit
}
