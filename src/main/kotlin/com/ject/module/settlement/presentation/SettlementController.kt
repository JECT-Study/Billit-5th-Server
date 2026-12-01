package com.ject.module.settlement.presentation

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.global.response.ApiResponse
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.StartSettlementPreparationCommand
import com.ject.module.settlement.presentation.request.StartSettlementPreparationRequest
import com.ject.module.settlement.presentation.response.SettlementLockExpiryResponse
import com.ject.module.settlement.presentation.response.SettlementPreparationResponse
import com.ject.module.settlement.presentation.response.SettlementPreparationViewResponse
import com.ject.module.settlement.usecase.CancelSettlementPreparationUseCase
import com.ject.module.settlement.usecase.ExtendSettlementPreparationLockUseCase
import com.ject.module.settlement.usecase.GetSettlementPreparationUseCase
import com.ject.module.settlement.usecase.StartSettlementPreparationUseCase
import jakarta.validation.constraints.Pattern
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.UUID

@RestController
@RequestMapping("/api/v1/trips/{tripId}/settlements")
class SettlementController(
    private val startSettlementPreparationUseCase: StartSettlementPreparationUseCase,
    private val getSettlementPreparationUseCase: GetSettlementPreparationUseCase,
    private val extendSettlementPreparationLockUseCase: ExtendSettlementPreparationLockUseCase,
    private val cancelSettlementPreparationUseCase: CancelSettlementPreparationUseCase,
) {
    /** `Location`은 같은 정산 준비의 조회 주소입니다. */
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
            .created(URI.create("/api/v1/trips/$tripId/settlements/${preparation.settlementId}/preparation"))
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

    @GetMapping("/{settlementId}/preparation")
    fun getSettlementPreparation(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @PathVariable settlementId: Long,
        @RequestHeader(LOCK_TOKEN_HEADER) @Pattern(regexp = UUID_PATTERN) lockToken: String,
    ): ResponseEntity<ApiResponse<SettlementPreparationViewResponse>> {
        val preparation = getSettlementPreparationUseCase.get(memberId(accessToken), tripId, settlementId, UUID.fromString(lockToken))

        return ResponseEntity.ok(
            ApiResponse(
                SettlementPreparationViewResponse(
                    settlementId = preparation.settlementId.toString(),
                    status = SettlementStatus.DRAFT,
                    expenseIds = preparation.expenseIds.map { it.toString() },
                    // shortcut: 준비 중 정산 방식을 저장하는 기능(미리보기)이 아직 없어 항상 null입니다. 그 기능을 만들 때 저장한 방식으로 바꿉니다.
                    settlementMethod = null,
                    expiresAt = preparation.expiresAt,
                    createdAt = null,
                ),
            ),
        )
    }

    @PatchMapping("/{settlementId}/preparation-lock")
    fun extendSettlementPreparationLock(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @PathVariable settlementId: Long,
        @RequestHeader(LOCK_TOKEN_HEADER) @Pattern(regexp = UUID_PATTERN) lockToken: String,
    ): ResponseEntity<ApiResponse<SettlementLockExpiryResponse>> {
        val expiresAt =
            extendSettlementPreparationLockUseCase.extend(memberId(accessToken), tripId, settlementId, UUID.fromString(lockToken))

        return ResponseEntity.ok(ApiResponse(SettlementLockExpiryResponse(expiresAt = expiresAt)))
    }

    @DeleteMapping("/{settlementId}/preparation")
    fun cancelSettlementPreparation(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @PathVariable settlementId: Long,
        @RequestHeader(LOCK_TOKEN_HEADER) @Pattern(regexp = UUID_PATTERN) lockToken: String,
    ): ResponseEntity<Void> {
        cancelSettlementPreparationUseCase.cancel(memberId(accessToken), tripId, settlementId, UUID.fromString(lockToken))

        return ResponseEntity.noContent().build<Void>()
    }

    /** 숫자가 아닌 ID는 어떤 지출도 가리킬 수 없으므로 경로의 숫자 ID와 같이 400으로 거절합니다. */
    private fun id(value: String): Long = value.toLongOrNull() ?: throw BusinessException(CommonErrorCode.INVALID_REQUEST)

    private fun memberId(accessToken: Jwt): Long = checkNotNull(accessToken.subject).toLong()

    companion object {
        private const val LOCK_TOKEN_HEADER = "X-Lock-Token"

        /** 8-4-4-4-12자리 16진수 표기만 받습니다. `UUID.fromString`은 자릿수가 모자란 값도 받으므로 형식을 먼저 확인합니다. */
        private const val UUID_PATTERN = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
    }
}
