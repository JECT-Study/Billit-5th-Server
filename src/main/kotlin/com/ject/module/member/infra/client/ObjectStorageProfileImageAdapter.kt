package com.ject.module.member.infra.client

import com.ject.external.storage.ObjectStorage
import com.ject.external.storage.ObjectStorageException
import com.ject.module.member.usecase.port.ProfileImageStoragePort
import io.github.oshai.kotlinlogging.KotlinLogging
import java.time.Duration

/** 오브젝트 스토리지에 프로필 이미지를 저장합니다. 저장 실패는 [ObjectStorageException] 그대로 공통 오류 처리로 넘깁니다. */
class ObjectStorageProfileImageAdapter(
    private val objectStorage: ObjectStorage,
) : ProfileImageStoragePort {
    override fun upload(
        key: String,
        image: ByteArray,
        mediaType: String,
    ) = objectStorage.put(key, image, mediaType)

    override fun createDownloadUrl(key: String): String = objectStorage.createDownloadUrl(key, DOWNLOAD_URL_EXPIRES_IN).url.toString()

    override fun delete(key: String) {
        try {
            objectStorage.delete(key)
        } catch (exception: ObjectStorageException) {
            log.warn { "event=profile_image_delete_failed reason=${exception.reason} storageStatus=${exception.statusCode}" }
        }
    }

    companion object {
        private val DOWNLOAD_URL_EXPIRES_IN = Duration.ofHours(1)
        private val log = KotlinLogging.logger {}
    }
}
