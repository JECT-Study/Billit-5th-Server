package com.ject.external.storage

import java.time.Duration

interface ObjectStorage {
    fun createUploadUrl(
        key: String,
        expiresIn: Duration,
    ): StorageAccessUrl

    fun createDownloadUrl(
        key: String,
        expiresIn: Duration,
    ): StorageAccessUrl

    /** 서버가 받은 [content]를 [key]에 직접 저장합니다. 같은 키의 객체가 있으면 덮어씁니다. */
    fun put(
        key: String,
        content: ByteArray,
        contentType: String,
    )

    fun head(key: String): ObjectMetadata

    fun delete(key: String)
}
