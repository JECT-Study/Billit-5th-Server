package com.ject.module.member.domain

/** 프로필 이미지로 받는 형식입니다. 요청의 Content-Type이나 파일명이 아니라 파일 앞부분의 형식 표시로 판단합니다. */
enum class ProfileImageType(
    val mediaType: String,
    val extension: String,
) {
    JPEG("image/jpeg", "jpg"),
    PNG("image/png", "png"),
    WEBP("image/webp", "webp"),
    ;

    companion object {
        /** [bytes]의 형식 표시가 받는 형식 중 하나이면 그 형식을, 아니면 `null`을 반환합니다. */
        fun of(bytes: ByteArray): ProfileImageType? =
            when {
                bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> JPEG
                bytes.ascii(0, 8) == "\u0089PNG\r\n\u001A\n" -> PNG
                bytes.ascii(0, 4) == "RIFF" && bytes.ascii(8, 12) == "WEBP" -> WEBP
                else -> null
            }

        private fun ByteArray.ascii(
            from: Int,
            to: Int,
        ): String? = if (size >= to) String(this, from, to - from, Charsets.ISO_8859_1) else null
    }
}
