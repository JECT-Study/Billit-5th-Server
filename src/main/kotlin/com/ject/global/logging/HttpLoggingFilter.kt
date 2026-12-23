package com.ject.global.logging

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.security.core.context.SecurityContext
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.servlet.HandlerMapping
import java.util.UUID
import java.util.regex.Pattern

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class HttpLoggingFilter : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        var requestId = request.getHeader(REQUEST_ID_HEADER)
        if (requestId == null || !VALID_REQUEST_ID.matcher(requestId).matches()) {
            requestId = UUID.randomUUID().toString()
        }
        response.setHeader(REQUEST_ID_HEADER, requestId)
        val startedAt = System.nanoTime()
        var completed = false
        MDC.putCloseable(REQUEST_ID_MDC_KEY, requestId).use {
            try {
                filterChain.doFilter(request, response)
                completed = true
            } finally {
                val uri = request.requestURI
                val shouldLog = uri != "/actuator" && !uri.startsWith("/actuator/") && uri !in HEALTH_CHECK_PATHS
                if (shouldLog) {
                    val path = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)?.toString() ?: uri
                    val status = if (!completed && response.status < 400) 500 else response.status
                    val durationMillis = (System.nanoTime() - startedAt) / 1_000_000
                    log.atInfo {
                        message = "HTTP ${request.method} $path -> $status (${durationMillis}ms)"
                        payload =
                            mapOf(
                                "event" to "http_request",
                                "http_method" to request.method,
                                "uri" to path,
                                "status" to status,
                                "duration_ms" to durationMillis,
                                "error_code" to request.getAttribute(ERROR_CODE_ATTRIBUTE),
                                "error_fields" to request.getAttribute(ERROR_FIELDS_ATTRIBUTE),
                                "auth_failure" to request.getAttribute(AUTH_FAILURE_ATTRIBUTE),
                                "member_id" to memberId(request),
                            ).filterValues { it != null }
                    }
                }
            }
        }
    }

    // 이 필터가 끝날 때는 SecurityContextHolder가 비워져 있어, 인증 필터가 요청에 저장한 값을 읽습니다.
    private fun memberId(request: HttpServletRequest): String? {
        val context = request.getAttribute(RequestAttributeSecurityContextRepository.DEFAULT_REQUEST_ATTR_NAME) as? SecurityContext
        return context?.authentication?.name
    }

    companion object {
        const val ERROR_CODE_ATTRIBUTE = "com.ject.errorCode"
        const val ERROR_FIELDS_ATTRIBUTE = "com.ject.errorFields"
        const val AUTH_FAILURE_ATTRIBUTE = "com.ject.authFailure"
        const val REQUEST_ID_HEADER = "X-Request-Id"
        const val REQUEST_ID_MDC_KEY = "requestId"
        private val log = KotlinLogging.logger {}
        private val VALID_REQUEST_ID = Pattern.compile("[A-Za-z0-9._:-]{1,128}")
        private val HEALTH_CHECK_PATHS = setOf("/healthz", "/readyz")
    }
}
