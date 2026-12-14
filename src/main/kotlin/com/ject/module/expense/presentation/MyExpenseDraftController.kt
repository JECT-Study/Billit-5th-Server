package com.ject.module.expense.presentation

import com.ject.global.pagination.PageResponse
import com.ject.module.expense.presentation.request.ListExpenseDraftsRequest
import com.ject.module.expense.presentation.response.ExpenseDraftSummaryResponse
import com.ject.module.expense.usecase.ListMyExpenseDraftsUseCase
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/me/expense-drafts")
class MyExpenseDraftController(
    private val listMyExpenseDraftsUseCase: ListMyExpenseDraftsUseCase,
) {
    @GetMapping
    fun listMyExpenseDrafts(
        @AuthenticationPrincipal accessToken: Jwt,
        @Valid request: ListExpenseDraftsRequest,
    ): ResponseEntity<PageResponse<ExpenseDraftSummaryResponse>> {
        val result = listMyExpenseDraftsUseCase.list(memberId(accessToken), request.page, request.size)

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

    private fun memberId(accessToken: Jwt): Long = checkNotNull(accessToken.subject).toLong()
}
