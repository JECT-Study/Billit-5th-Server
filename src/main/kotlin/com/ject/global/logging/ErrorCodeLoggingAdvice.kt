package com.ject.global.logging

import com.ject.global.error.ErrorResponse
import org.springframework.core.MethodParameter
import org.springframework.http.MediaType
import org.springframework.http.converter.HttpMessageConverter
import org.springframework.http.server.ServerHttpRequest
import org.springframework.http.server.ServerHttpResponse
import org.springframework.http.server.ServletServerHttpRequest
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice

/** 응답한 오류 코드와 입력 오류가 난 필드 이름을 [HttpLoggingFilter]가 요청 완료 로그에 남기도록 전달합니다. */
@RestControllerAdvice
class ErrorCodeLoggingAdvice : ResponseBodyAdvice<Any> {
    override fun supports(
        returnType: MethodParameter,
        converterType: Class<out HttpMessageConverter<*>>,
    ): Boolean = true

    override fun beforeBodyWrite(
        body: Any?,
        returnType: MethodParameter,
        selectedContentType: MediaType,
        selectedConverterType: Class<out HttpMessageConverter<*>>,
        request: ServerHttpRequest,
        response: ServerHttpResponse,
    ): Any? {
        if (body is ErrorResponse && request is ServletServerHttpRequest) {
            request.servletRequest.setAttribute(HttpLoggingFilter.ERROR_CODE_ATTRIBUTE, body.code)
            request.servletRequest.setAttribute(HttpLoggingFilter.ERROR_FIELDS_ATTRIBUTE, body.errors?.joinToString { it.field })
        }
        return body
    }
}
