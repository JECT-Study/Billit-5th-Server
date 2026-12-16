package com.ject.module.exchangerate.usecase.port

/** 고시 기관이 장애, 타임아웃이나 해석할 수 없는 응답으로 환율을 주지 못했습니다. 고시값이 없다는 뜻이 아닙니다. */
class ReferenceRateProviderUnavailableException(
    cause: Throwable? = null,
) : RuntimeException("고시 기관에서 환율을 조회하지 못했습니다.", cause)
