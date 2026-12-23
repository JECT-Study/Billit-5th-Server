package com.ject.module.member.infra

import com.ject.external.storage.ObjectStorage
import com.ject.module.member.implement.PolicyContentUrlCreator
import com.ject.module.member.infra.client.ObjectStorageProfileImageAdapter
import com.ject.module.member.infra.client.UnavailableProfileImageStorageAdapter
import com.ject.module.member.usecase.port.ProfileImageStoragePort
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
@EnableConfigurationProperties(PolicyProperties::class)
class MemberConfig {
    @Bean
    fun policyContentUrlCreator(properties: PolicyProperties): PolicyContentUrlCreator = PolicyContentUrlCreator(properties.contentBaseUrl)

    /** 오브젝트 스토리지를 끈 환경이면 기동 시 WARN 로그를 한 번 남기고 503으로 응답하는 구현을 씁니다. */
    @Bean
    fun profileImageStoragePort(objectStorage: ObjectProvider<ObjectStorage>): ProfileImageStoragePort {
        val storage = objectStorage.ifAvailable
        if (storage != null) {
            return ObjectStorageProfileImageAdapter(storage)
        }
        log.warn { "event=profile_image_storage_unavailable impact=profile_image_change_returns_503" }
        return UnavailableProfileImageStorageAdapter()
    }

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
