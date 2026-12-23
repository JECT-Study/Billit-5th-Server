package com.ject.module.settlement.presentation

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.global.pagination.PageResponse
import com.ject.global.response.ApiResponse
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.presentation.request.ListMySettlementsRequest
import com.ject.module.settlement.presentation.response.SettlementStatementResponse
import com.ject.module.settlement.presentation.response.SettlementSummaryResponse
import com.ject.module.settlement.presentation.response.StatementSummaryResponse
import com.ject.module.settlement.usecase.GetMySettlementStatementUseCase
import com.ject.module.settlement.usecase.ListMySettlementsUseCase
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/me/settlement-statements")
class MySettlementStatementController(
    private val listMySettlementsUseCase: ListMySettlementsUseCase,
    private val getMySettlementStatementUseCase: GetMySettlementStatementUseCase,
) {
    /** 상태 필터는 발행한 정산의 상태만 받으므로 `DRAFT`는 400으로 거절합니다. */
    @GetMapping
    fun listMySettlements(
        @AuthenticationPrincipal accessToken: Jwt,
        @Valid request: ListMySettlementsRequest,
    ): ResponseEntity<PageResponse<StatementSummaryResponse>> {
        if (request.status == SettlementStatus.DRAFT) {
            throw BusinessException(CommonErrorCode.INVALID_REQUEST)
        }
        val result = listMySettlementsUseCase.list(memberId(accessToken), request.status, request.page, request.size, request.tripId)

        return ResponseEntity.ok(
            PageResponse.from(
                data =
                    result.items.map { item ->
                        StatementSummaryResponse(
                            settlementId = item.summary.settlementId.toString(),
                            tripId = item.summary.tripId.toString(),
                            tripName = item.tripName,
                            tripStartDate = item.tripStartDate,
                            tripEndDate = item.tripEndDate,
                            status = item.summary.status,
                            settlementMethod = methodType(item.summary.settlementMethod),
                            expenseCount = item.summary.expenseCount,
                            createdAt = item.summary.createdAt,
                            totals = item.summary.totals.map { SettlementSummaryResponse.CurrencyTotal(it.currency, amount(it.amount)) },
                            tripMemberId = item.tripMemberId.toString(),
                            mySendTotals =
                                item.summary.mySendTotals?.map {
                                    SettlementSummaryResponse.CurrencyTotal(it.currency, amount(it.amount))
                                },
                        )
                    },
                page = request.page,
                size = request.size,
                totalElements = result.totalElements,
                hasNext = result.hasNext,
            ),
        )
    }

    @GetMapping("/{settlementId}")
    fun getMySettlementStatement(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable settlementId: Long,
    ): ResponseEntity<ApiResponse<SettlementStatementResponse>> =
        ResponseEntity.ok(ApiResponse(getMySettlementStatementUseCase.get(memberId(accessToken), settlementId).toResponse()))

    private fun memberId(accessToken: Jwt): Long = checkNotNull(accessToken.subject).toLong()
}
