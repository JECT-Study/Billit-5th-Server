package com.ject.module.expense.presentation

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.global.pagination.PageResponse
import com.ject.global.response.ApiResponse
import com.ject.module.expense.domain.ExpenseDraftItem
import com.ject.module.expense.domain.ExpenseDraftResult
import com.ject.module.expense.domain.SaveExpenseDraftCommand
import com.ject.module.expense.domain.SplitType
import com.ject.module.expense.presentation.request.ListExpenseDraftsRequest
import com.ject.module.expense.presentation.request.SaveExpenseDraftRequest
import com.ject.module.expense.presentation.response.ExpenseDraftResponse
import com.ject.module.expense.presentation.response.ExpenseDraftSummaryResponse
import com.ject.module.expense.usecase.CreateExpenseDraftUseCase
import com.ject.module.expense.usecase.DeleteExpenseDraftUseCase
import com.ject.module.expense.usecase.GetExpenseDraftUseCase
import com.ject.module.expense.usecase.ListExpenseDraftsUseCase
import com.ject.module.expense.usecase.UpdateExpenseDraftUseCase
import jakarta.validation.Valid
import jakarta.validation.constraints.Pattern
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.net.URI
import java.util.UUID

@RestController
@RequestMapping("/api/v1/trips/{tripId}/expense-drafts")
class ExpenseDraftController(
    private val createExpenseDraftUseCase: CreateExpenseDraftUseCase,
    private val listExpenseDraftsUseCase: ListExpenseDraftsUseCase,
    private val getExpenseDraftUseCase: GetExpenseDraftUseCase,
    private val updateExpenseDraftUseCase: UpdateExpenseDraftUseCase,
    private val deleteExpenseDraftUseCase: DeleteExpenseDraftUseCase,
) {
    /** 처음 만든 요청과 같은 회원이 같은 고유키로 다시 보낸 요청 모두 201과 `Location`으로 응답합니다. */
    @PostMapping
    fun createExpenseDraft(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @RequestHeader(IDEMPOTENCY_KEY_HEADER) @Pattern(regexp = UUID_PATTERN) idempotencyKey: String,
        @Valid @RequestBody request: SaveExpenseDraftRequest,
    ): ResponseEntity<ApiResponse<ExpenseDraftResponse>> {
        val draft = createExpenseDraftUseCase.create(memberId(accessToken), tripId, UUID.fromString(idempotencyKey), request.toCommand())

        return ResponseEntity
            .created(URI.create("/api/v1/trips/$tripId/expense-drafts/${draft.expenseDraftId}"))
            .body(ApiResponse(draft.toResponse()))
    }

    @GetMapping
    fun listExpenseDrafts(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @Valid request: ListExpenseDraftsRequest,
    ): ResponseEntity<PageResponse<ExpenseDraftSummaryResponse>> {
        val result = listExpenseDraftsUseCase.list(memberId(accessToken), tripId, request.page, request.size)

        return ResponseEntity.ok(
            PageResponse.from(
                data = result.items.map { it.toResponse() },
                page = request.page,
                size = request.size,
                totalElements = result.totalElements,
                hasNext = result.hasNext,
            ),
        )
    }

    @GetMapping("/{expenseDraftId}")
    fun getExpenseDraft(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @PathVariable expenseDraftId: Long,
    ): ResponseEntity<ApiResponse<ExpenseDraftResponse>> =
        ResponseEntity.ok(ApiResponse(getExpenseDraftUseCase.get(memberId(accessToken), tripId, expenseDraftId).toResponse()))

    /** 이미 지운 지출 임시저장본이면 새로 만들지 않고 404로 응답합니다. */
    @PutMapping("/{expenseDraftId}")
    fun updateExpenseDraft(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @PathVariable expenseDraftId: Long,
        @Valid @RequestBody request: SaveExpenseDraftRequest,
    ): ResponseEntity<ApiResponse<ExpenseDraftResponse>> {
        val draft = updateExpenseDraftUseCase.update(memberId(accessToken), tripId, expenseDraftId, request.toCommand())

        return ResponseEntity.ok(ApiResponse(draft.toResponse()))
    }

    /** 이미 지운 지출 임시저장본을 다시 지우면 404로 응답합니다. */
    @DeleteMapping("/{expenseDraftId}")
    fun deleteExpenseDraft(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @PathVariable expenseDraftId: Long,
    ): ResponseEntity<Void> {
        deleteExpenseDraftUseCase.delete(memberId(accessToken), tripId, expenseDraftId)

        return ResponseEntity.noContent().build<Void>()
    }

    /** 참여자 ID는 `BIGINT` 범위의 양의 정수 문자열만 받습니다. 아니면 경로의 숫자 ID와 같이 400으로 거절합니다. */
    private fun participantId(value: String): Long =
        value.takeIf { POSITIVE_ID.matches(it) }?.toLongOrNull() ?: throw BusinessException(CommonErrorCode.INVALID_REQUEST)

    /** 지출 임시저장본 생성과 수정이 같은 요청 본문을 받으므로 업무 입력으로 바꾸는 변환도 함께 씁니다. */
    private fun SaveExpenseDraftRequest.toCommand(): SaveExpenseDraftCommand =
        SaveExpenseDraftCommand(
            name = name,
            splitType =
                when (splitType) {
                    null, ExpenseSplitType.EQUAL -> SplitType.EQUAL
                    ExpenseSplitType.BY_ITEM -> SplitType.ITEM
                },
            currency = currency,
            paidDate = paidDate,
            paymentMethod = paymentMethod,
            payerTripMemberId = payerTripMemberId?.let { participantId(it) },
            amount = amount?.let(::BigDecimal),
            discountAmount = discountAmount?.let(::BigDecimal),
            exchangeRate = exchangeRate?.let(::BigDecimal),
            exchangeRateSource = exchangeRateSource,
            exchangeRateProvider = exchangeRateProvider,
            exchangeRateBaseDate = exchangeRateBaseDate,
            tripMemberIds = tripMemberIds.orEmpty().map { participantId(it) },
            items =
                items.orEmpty().map { item ->
                    ExpenseDraftItem(
                        name = item.name,
                        originalName = item.originalName,
                        amount = item.amount?.let(::BigDecimal),
                        discountAmount = item.discountAmount?.let(::BigDecimal),
                        tripMemberIds = item.tripMemberIds.orEmpty().map { participantId(it) },
                    )
                },
        )

    private fun ExpenseDraftResult.toResponse(): ExpenseDraftResponse =
        ExpenseDraftResponse(
            expenseDraftId = expenseDraftId.toString(),
            tripId = tripId.toString(),
            name = name,
            splitType =
                when (splitType) {
                    SplitType.EQUAL -> ExpenseSplitType.EQUAL
                    SplitType.ITEM -> ExpenseSplitType.BY_ITEM
                },
            currency = currency,
            paidDate = paidDate,
            paymentMethod = paymentMethod,
            payerTripMemberId = payerTripMemberId?.toString(),
            amount = amount?.let(::draftAmount),
            discountAmount = discountAmount?.let(::draftAmount),
            exchangeRate = exchangeRate?.let(::draftAmount),
            exchangeRateSource = exchangeRateSource,
            exchangeRateProvider = exchangeRateProvider,
            exchangeRateBaseDate = exchangeRateBaseDate,
            tripMemberIds = tripMemberIds.map { it.toString() },
            items =
                items.map {
                    ExpenseDraftResponse.Item(
                        name = it.name,
                        originalName = it.originalName,
                        amount = it.amount?.let(::draftAmount),
                        discountAmount = it.discountAmount?.let(::draftAmount),
                        tripMemberIds = it.tripMemberIds.map { tripMemberId -> tripMemberId.toString() },
                    )
                },
            savedAt = savedAt,
        )

    private fun memberId(accessToken: Jwt): Long = checkNotNull(accessToken.subject).toLong()

    companion object {
        private const val IDEMPOTENCY_KEY_HEADER = "Idempotency-Key"

        /** 8-4-4-4-12자리 16진수 표기만 받습니다. `UUID.fromString`은 자릿수가 모자란 값도 받으므로 형식을 먼저 확인합니다. */
        private const val UUID_PATTERN = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"

        /** 0으로 시작하지 않는 양의 정수입니다. `BIGINT` 범위는 숫자로 바꿀 때 확인합니다. */
        private val POSITIVE_ID = Regex("[1-9][0-9]*")
    }
}
