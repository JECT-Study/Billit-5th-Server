package com.ject.module.trip.infra

import com.ject.external.storage.ObjectStorage
import com.ject.module.trip.implement.TripInvitationUrlCreator
import com.ject.module.trip.infra.client.ObjectStorageProfileImageUrlAdapter
import com.ject.module.trip.infra.client.UnavailableProfileImageUrlAdapter
import com.ject.module.trip.usecase.port.ProfileImageUrlPort
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
@EnableConfigurationProperties(TripInvitationProperties::class, TripConfirmationProperties::class)
class TripConfig {
    @Bean
    fun tripInvitationUrlCreator(properties: TripInvitationProperties): TripInvitationUrlCreator =
        TripInvitationUrlCreator(properties.baseUrl)

    /** 오브젝트 스토리지를 끈 환경이면 기동 시 WARN 로그를 한 번 남기고 참여자 프로필 이미지 주소를 `null`로 두는 구현을 씁니다. */
    @Bean
    fun profileImageUrlPort(objectStorage: ObjectProvider<ObjectStorage>): ProfileImageUrlPort {
        val storage = objectStorage.ifAvailable
        if (storage != null) {
            return ObjectStorageProfileImageUrlAdapter(storage)
        }
        log.warn { "event=participant_profile_image_url_unavailable impact=trip_detail_profile_image_url_null" }
        return UnavailableProfileImageUrlAdapter()
    }

    companion object {
        private val log = KotlinLogging.logger {}
    }
}
