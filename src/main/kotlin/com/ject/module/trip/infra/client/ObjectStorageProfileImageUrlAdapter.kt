package com.ject.module.trip.infra.client

import com.ject.external.storage.ObjectStorage
import com.ject.external.storage.ObjectStorageException
import com.ject.module.trip.usecase.port.ProfileImageUrlPort
import io.github.oshai.kotlinlogging.KotlinLogging
import java.time.Duration

/**
 * 오브젝트 스토리지의 임시 다운로드 주소를 만듭니다. 서명에 실패하면 여행 상세 조회를 실패시키지 않도록 `null`을 반환합니다.
 * 실패 로그에는 객체 키와 원인 예외의 메시지를 넣지 않고, 공통 예외 처리기처럼 최하위 원인 예외의 클래스명만 남깁니다.
 */
class ObjectStorageProfileImageUrlAdapter(
    private val objectStorage: ObjectStorage,
) : ProfileImageUrlPort {
    override fun createUrl(profileImageKey: String): String? {
        try {
            return objectStorage.createDownloadUrl(profileImageKey, URL_EXPIRES_IN).url.toString()
        } catch (exception: ObjectStorageException) {
            val rootCauseType = generateSequence(exception.cause) { it.cause }.lastOrNull()?.javaClass?.name
            log.warn { "event=participant_profile_image_url_failed reason=${exception.reason} rootCauseType=$rootCauseType" }
            return null
        }
    }

    companion object {
        private val URL_EXPIRES_IN = Duration.ofHours(1)
        private val log = KotlinLogging.logger {}
    }
}
