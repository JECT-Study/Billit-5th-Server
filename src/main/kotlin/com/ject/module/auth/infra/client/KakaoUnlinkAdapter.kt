package com.ject.module.auth.infra.client

import com.ject.external.kakao.KakaoUnlinkClient
import com.ject.external.kakao.KakaoUnlinkException
import com.ject.global.error.BusinessException
import com.ject.module.auth.domain.AuthErrorCode
import com.ject.module.auth.infra.SocialLoginProperties
import com.ject.module.auth.usecase.port.KakaoUnlinkPort
import io.github.oshai.kotlinlogging.KotlinLogging
import io.micrometer.observation.ObservationRegistry
import org.springframework.stereotype.Component

/**
 * 카카오 연결 끊기를 [KakaoUnlinkClient]로 호출합니다.
 *
 * - 어드민 키가 비어 있으면 기동 시와 연결 끊기를 건너뛸 때마다 WARN 로그를 남기고, 카카오 호출 없이 성공으로 끝냅니다.
 * - 어드민 키, 카카오 회원번호와 카카오 응답 본문은 로그에 남기지 않습니다.
 */
@Component
class KakaoUnlinkAdapter(
    properties: SocialLoginProperties,
    observationRegistry: ObservationRegistry = ObservationRegistry.NOOP,
) : KakaoUnlinkPort {
    private val client =
        properties.kakao.adminKey
            .takeIf { it.isNotBlank() }
            ?.let { KakaoUnlinkClient(adminKey = it, unlinkUri = properties.kakao.unlinkUri, observationRegistry = observationRegistry) }

    init {
        if (client == null) {
            log.warn { "event=kakao_admin_key_missing impact=kakao_unlink_skipped" }
        }
    }

    override fun unlink(kakaoUserId: String) {
        val client =
            client ?: run {
                log.warn { "event=kakao_unlink_skipped reason=admin_key_missing" }
                return
            }
        try {
            client.unlink(kakaoUserId)
        } catch (exception: KakaoUnlinkException) {
            log.error {
                "event=kakao_unlink_failed status=${exception.statusCode} code=${exception.errorCode} cause=${exception.cause?.javaClass?.simpleName}"
            }
            throw BusinessException(AuthErrorCode.SOCIAL_PROVIDER_UNAVAILABLE)
        }
    }

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
