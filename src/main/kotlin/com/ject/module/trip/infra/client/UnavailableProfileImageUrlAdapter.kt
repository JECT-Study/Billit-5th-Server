package com.ject.module.trip.infra.client

import com.ject.module.trip.usecase.port.ProfileImageUrlPort
import io.github.oshai.kotlinlogging.KotlinLogging

/** 오브젝트 스토리지를 끈(`app.storage.enabled=false`) 환경에서 씁니다. 저장소를 호출하지 않고 WARN 로그를 남긴 뒤 `null`을 반환합니다. */
class UnavailableProfileImageUrlAdapter : ProfileImageUrlPort {
    override fun createUrl(profileImageKey: String): String? {
        log.warn { "event=participant_profile_image_url_failed reason=STORAGE_DISABLED" }
        return null
    }

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
