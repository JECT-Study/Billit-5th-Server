package com.ject.module.notification.infra

import com.ject.external.expo.ExpoPushClient
import com.ject.external.expo.ExpoPushProperties
import com.ject.global.config.RequestIdTaskDecorator
import com.ject.module.notification.infra.client.DisabledPushSendAdapter
import com.ject.module.notification.infra.client.ExpoPushSendAdapter
import com.ject.module.notification.usecase.port.PushSendPort
import io.github.oshai.kotlinlogging.KotlinLogging
import io.micrometer.observation.ObservationRegistry
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

/**
 * `app.expo-push.enabled`가 `false`이면 기동 시 WARN 로그를 한 번 남기고 푸시를 보내지 않는 구현을 씁니다.
 *
 * 푸시 발송은 알림 저장과 다른 스레드 풀(`pushExecutor`)에서 실행합니다. Expo가 느리거나 응답하지 않아도 알림 이벤트 처리가 밀려 알림함 저장이 버려지지 않게 하기 위해서입니다.
 */
@Configuration
@EnableConfigurationProperties(ExpoPushProperties::class)
class PushSendConfig {
    @Bean
    fun pushSendPort(
        properties: ExpoPushProperties,
        observationRegistry: ObservationRegistry,
    ): PushSendPort {
        if (properties.enabled) {
            return ExpoPushSendAdapter(ExpoPushClient(properties, observationRegistry), properties.retryDelays)
        }
        log.warn { "event=push_send_disabled impact=notification_inbox_only" }
        return DisabledPushSendAdapter()
    }

    /** 작업 큐가 가득 차면 그 푸시를 버리고 `push_send_rejected` 로그를 남깁니다. 알림함에는 이미 저장돼 있습니다. */
    @Bean
    fun pushExecutor(): ThreadPoolTaskExecutor {
        val executor = ThreadPoolTaskExecutor()
        executor.corePoolSize = PUSH_POOL_SIZE
        executor.maxPoolSize = PUSH_POOL_SIZE
        executor.queueCapacity = PUSH_QUEUE_CAPACITY
        executor.setThreadNamePrefix("push-")
        executor.setTaskDecorator(RequestIdTaskDecorator())
        executor.setRejectedExecutionHandler { _, pool ->
            log.error {
                "event=push_send_rejected activeCount=${pool.activeCount} queueSize=${pool.queue.size} shutdown=${pool.isShutdown}"
            }
        }
        return executor
    }

    companion object {
        private val log = KotlinLogging.logger {}
        private const val PUSH_POOL_SIZE = 2
        private const val PUSH_QUEUE_CAPACITY = 1_000
    }
}
