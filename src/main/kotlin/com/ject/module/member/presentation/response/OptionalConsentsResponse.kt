package com.ject.module.member.presentation.response

import com.ject.module.member.domain.OptionalConsentsResult

data class OptionalConsentsResponse(
    val isOverseasTransferAgreed: Boolean,
    val isUsageAnalyticsAgreed: Boolean,
    val isErrorAnalyticsAgreed: Boolean,
) {
    companion object {
        fun from(result: OptionalConsentsResult): OptionalConsentsResponse =
            OptionalConsentsResponse(
                isOverseasTransferAgreed = result.overseasTransferAgreed,
                isUsageAnalyticsAgreed = result.usageAnalyticsAgreed,
                isErrorAnalyticsAgreed = result.errorAnalyticsAgreed,
            )
    }
}
