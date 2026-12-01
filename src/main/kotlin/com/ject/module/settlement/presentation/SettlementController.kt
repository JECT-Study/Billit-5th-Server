package com.ject.module.settlement.presentation

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.global.response.ApiResponse
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.StartSettlementPreparationCommand
import com.ject.module.settlement.presentation.request.StartSettlementPreparationRequest
import com.ject.module.settlement.presentation.response.SettlementPreparationResponse
import com.ject.module.settlement.usecase.StartSettlementPreparationUseCase
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/trips/{tripId}/settlements")
class SettlementController(
    private val startSettlementPreparationUseCase: StartSettlementPreparationUseCase,
) {
    @PostMapping
    fun startSettlementPreparation(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @RequestBody request: StartSettlementPreparationRequest,
    ): ResponseEntity<ApiResponse<SettlementPreparationResponse>> {
        val command =
            when (request.selectionMode) {
                SettlementSelectionMode.EXPLICIT -> {
                    if (request.expenseIds.isNullOrEmpty() || request.filter != null || request.excludedExpenseIds != null) {
                        throw BusinessException(CommonErrorCode.INVALID_REQUEST)
                    }
                    StartSettlementPreparationCommand.Explicit(request.expenseIds.map { id(it) })
                }

                SettlementSelectionMode.FILTER -> {
                    if (request.filter == null || request.excludedExpenseIds == null || request.expenseIds != null) {
                        throw BusinessException(CommonErrorCode.INVALID_REQUEST)
                    }
                    StartSettlementPreparationCommand.Filter(
                        fromDate = request.filter.fromDate,
                        toDate = request.filter.toDate,
                        excludedExpenseIds = request.excludedExpenseIds.map { id(it) },
                    )
                }
            }
        val preparation = startSettlementPreparationUseCase.start(memberId(accessToken), tripId, command)

        return ResponseEntity
            .status(HttpStatus.CREATED)
            .body(
                ApiResponse(
                    SettlementPreparationResponse(
                        settlementId = preparation.settlementId.toString(),
                        status = SettlementStatus.DRAFT,
                        expenseIds = preparation.expenseIds.map { it.toString() },
                        settlementMethod = null,
                        lockToken = preparation.lockToken.toString(),
                        expiresAt = preparation.expiresAt,
                        createdAt = null,
                    ),
                ),
            )
    }

    /** 숫자가 아닌 ID는 어떤 지출도 가리킬 수 없으므로 경로의 숫자 ID와 같이 400으로 거절합니다. */
    private fun id(value: String): Long = value.toLongOrNull() ?: throw BusinessException(CommonErrorCode.INVALID_REQUEST)

    private fun memberId(accessToken: Jwt): Long = checkNotNull(accessToken.subject).toLong()
}
