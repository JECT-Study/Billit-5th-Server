package com.ject.module.settlement.presentation

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.global.pagination.PageResponse
import com.ject.global.response.ApiResponse
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.module.settlement.domain.StartSettlementPreparationCommand
import com.ject.module.settlement.presentation.request.ConfirmSettlementRequest
import com.ject.module.settlement.presentation.request.ListTripSettlementsRequest
import com.ject.module.settlement.presentation.request.PreviewSettlementRequest
import com.ject.module.settlement.presentation.request.StartSettlementPreparationRequest
import com.ject.module.settlement.presentation.response.ReceiptConfirmationResponse
import com.ject.module.settlement.presentation.response.SettlementCancellationResponse
import com.ject.module.settlement.presentation.response.SettlementDetailResponse
import com.ject.module.settlement.presentation.response.SettlementLockExpiryResponse
import com.ject.module.settlement.presentation.response.SettlementPreparationResponse
import com.ject.module.settlement.presentation.response.SettlementPreparationViewResponse
import com.ject.module.settlement.presentation.response.SettlementPreviewResponse
import com.ject.module.settlement.presentation.response.SettlementStatementResponse
import com.ject.module.settlement.presentation.response.SettlementSummaryResponse
import com.ject.module.settlement.usecase.CancelSettlementPreparationUseCase
import com.ject.module.settlement.usecase.CancelSettlementUseCase
import com.ject.module.settlement.usecase.ConfirmSettlementUseCase
import com.ject.module.settlement.usecase.ExtendSettlementPreparationLockUseCase
import com.ject.module.settlement.usecase.GetSettlementDetailUseCase
import com.ject.module.settlement.usecase.GetSettlementPreparationUseCase
import com.ject.module.settlement.usecase.GetSettlementStatementUseCase
import com.ject.module.settlement.usecase.ListTripSettlementsUseCase
import com.ject.module.settlement.usecase.PreviewSettlementUseCase
import com.ject.module.settlement.usecase.ReceiveTransferUseCase
import com.ject.module.settlement.usecase.StartSettlementPreparationUseCase
import jakarta.validation.Valid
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
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URI
import java.util.UUID

@RestController
@RequestMapping("/api/v1/trips/{tripId}/settlements")
class SettlementController(
    private val startSettlementPreparationUseCase: StartSettlementPreparationUseCase,
    private val getSettlementPreparationUseCase: GetSettlementPreparationUseCase,
    private val extendSettlementPreparationLockUseCase: ExtendSettlementPreparationLockUseCase,
    private val cancelSettlementPreparationUseCase: CancelSettlementPreparationUseCase,
    private val previewSettlementUseCase: PreviewSettlementUseCase,
    private val confirmSettlementUseCase: ConfirmSettlementUseCase,
    private val receiveTransferUseCase: ReceiveTransferUseCase,
    private val cancelSettlementUseCase: CancelSettlementUseCase,
    private val listTripSettlementsUseCase: ListTripSettlementsUseCase,
    private val getSettlementDetailUseCase: GetSettlementDetailUseCase,
    private val getSettlementStatementUseCase: GetSettlementStatementUseCase,
) {
    /** 상태 필터는 발행한 정산의 상태만 받으므로 `DRAFT`는 400으로 거절합니다. */
    @GetMapping
    fun listTripSettlements(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @Valid request: ListTripSettlementsRequest,
    ): ResponseEntity<PageResponse<SettlementSummaryResponse>> {
        if (request.status == SettlementStatus.DRAFT) {
            throw BusinessException(CommonErrorCode.INVALID_REQUEST)
        }
        val result = listTripSettlementsUseCase.list(memberId(accessToken), tripId, request.status, request.page, request.size)

        return ResponseEntity.ok(
            PageResponse.from(
                data =
                    result.items.map { item ->
                        SettlementSummaryResponse(
                            settlementId = item.settlementId.toString(),
                            tripId = item.tripId.toString(),
                            status = item.status,
                            settlementMethod = methodType(item.settlementMethod),
                            expenseCount = item.expenseCount,
                            createdAt = item.createdAt,
                            totals =
                                item.totals.map {
                                    SettlementSummaryResponse.CurrencyTotal(
                                        currency = it.currency,
                                        amount = amount(it.amount),
                                    )
                                },
                            mySendTotals =
                                item.mySendTotals.map {
                                    SettlementSummaryResponse.CurrencyTotal(currency = it.currency, amount = amount(it.amount))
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
    fun getSettlement(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @PathVariable settlementId: Long,
    ): ResponseEntity<ApiResponse<SettlementDetailResponse>> {
        val settlement = getSettlementDetailUseCase.get(memberId(accessToken), tripId, settlementId)

        return ResponseEntity.ok(
            ApiResponse(
                SettlementDetailResponse(
                    settlementId = settlement.settlementId.toString(),
                    tripId = settlement.tripId.toString(),
                    status = settlement.status,
                    settlementMethod = methodType(settlement.settlementMethod),
                    expenseCount = settlement.expenseCount,
                    createdAt = settlement.createdAt,
                    totals =
                        settlement.totals.map {
                            SettlementDetailResponse.Total(currency = it.currency, amount = amount(it.amount))
                        },
                    tripMemberIds = settlement.tripMemberIds.map { it.toString() },
                    transfers =
                        settlement.transfers.map {
                            SettlementDetailResponse.Transfer(
                                transferId = it.transferId.toString(),
                                senderTripMemberId = it.senderTripMemberId.toString(),
                                receiverTripMemberId = it.receiverTripMemberId.toString(),
                                currency = it.currency,
                                amount = amount(it.amount),
                                receivedAt = it.receivedAt,
                                isReceivable = it.isReceivable,
                            )
                        },
                ),
            ),
        )
    }

    @GetMapping("/{settlementId}/statements/{tripMemberId}")
    fun getSettlementStatement(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @PathVariable settlementId: Long,
        @PathVariable tripMemberId: Long,
    ): ResponseEntity<ApiResponse<SettlementStatementResponse>> {
        val statement = getSettlementStatementUseCase.get(memberId(accessToken), tripId, settlementId, tripMemberId)

        return ResponseEntity.ok(
            ApiResponse(
                SettlementStatementResponse(
                    settlementId = statement.settlementId.toString(),
                    tripId = statement.tripId.toString(),
                    tripName = statement.tripName,
                    status = statement.status,
                    settlementMethod = methodType(statement.settlementMethod),
                    expenseCount = statement.expenseCount,
                    createdAt = statement.createdAt,
                    totals =
                        statement.totals.map {
                            SettlementDetailResponse.Total(currency = it.currency, amount = amount(it.amount))
                        },
                    tripMemberId = statement.tripMemberId.toString(),
                    participants =
                        statement.participants.map {
                            SettlementStatementResponse.Participant(
                                tripMemberId = it.tripMemberId.toString(),
                                tripNickname = it.tripNickname,
                                participantStatus = it.participantStatus,
                            )
                        },
                    balances =
                        statement.balances.map {
                            SettlementStatementResponse.Balance(
                                tripMemberId = statement.tripMemberId.toString(),
                                currency = it.currency,
                                paidAmount = amount(it.paidAmount),
                                shareAmount = amount(it.shareAmount),
                                balance = amount(it.balance),
                            )
                        },
                    transfers =
                        statement.transfers.map {
                            SettlementDetailResponse.Transfer(
                                transferId = it.transferId.toString(),
                                senderTripMemberId = it.senderTripMemberId.toString(),
                                receiverTripMemberId = it.receiverTripMemberId.toString(),
                                currency = it.currency,
                                amount = amount(it.amount),
                                receivedAt = it.receivedAt,
                                isReceivable = it.isReceivable,
                            )
                        },
                    expenses =
                        statement.expenses.map {
                            SettlementStatementResponse.Expense(
                                expenseId = it.expenseId.toString(),
                                name = it.name,
                                paidDate = it.paidDate,
                                paymentMethod = it.paymentMethod,
                                currency = it.currency,
                                exchangeRate = amount(it.exchangeRate),
                                amount = amount(it.amount),
                                shareAmount = amount(it.shareAmount),
                                amountKrw = amount(it.amountKrw),
                                shareAmountKrw = amount(it.shareAmountKrw),
                            )
                        },
                ),
            ),
        )
    }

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
                    settlementMethod = preparation.settlementMethod?.let { methodType(it) },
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

    @PostMapping("/{settlementId}/previews")
    fun previewSettlement(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @PathVariable settlementId: Long,
        @RequestHeader(LOCK_TOKEN_HEADER) @Pattern(regexp = UUID_PATTERN) lockToken: String,
        @RequestBody request: PreviewSettlementRequest,
    ): ResponseEntity<ApiResponse<SettlementPreviewResponse>> {
        val settlementMethod =
            when (request.settlementMethod) {
                SettlementMethodType.KRW_UNIFIED -> SettlementMethod.SINGLE_CURRENCY
                SettlementMethodType.BY_CURRENCY -> SettlementMethod.BY_CURRENCY
            }
        val preview =
            previewSettlementUseCase.preview(memberId(accessToken), tripId, settlementId, UUID.fromString(lockToken), settlementMethod)

        return ResponseEntity.ok(
            ApiResponse(
                SettlementPreviewResponse(
                    settlementId = preview.settlementId.toString(),
                    settlementMethod = methodType(preview.settlementMethod),
                    expenseCount = preview.expenseCount,
                    totals =
                        preview.totals.map {
                            SettlementPreviewResponse.Total(
                                currency = it.currency,
                                amount = amount(it.amount),
                                expenseCount = it.expenseCount,
                                amountKrw = amount(it.amountKrw),
                            )
                        },
                    balances =
                        when (preview.settlementMethod) {
                            SettlementMethod.SINGLE_CURRENCY -> {
                                preview.balances.map {
                                    SettlementPreviewResponse.KrwUnifiedBalance(
                                        tripMemberId = it.tripMemberId.toString(),
                                        currency = it.currency,
                                        paidAmount = amount(it.paidAmount),
                                        shareAmount = amount(it.shareAmount),
                                        balance = amount(it.balance),
                                        shareDetails =
                                            it.shareDetails.map { share ->
                                                SettlementPreviewResponse.ShareDetail(
                                                    currency = share.currency,
                                                    shareAmount = amount(share.shareAmount),
                                                    shareAmountKrw = amount(share.shareAmountKrw),
                                                )
                                            },
                                    )
                                }
                            }

                            SettlementMethod.BY_CURRENCY -> {
                                preview.balances.map {
                                    SettlementPreviewResponse.ByCurrencyBalance(
                                        tripMemberId = it.tripMemberId.toString(),
                                        currency = it.currency,
                                        paidAmount = amount(it.paidAmount),
                                        shareAmount = amount(it.shareAmount),
                                        balance = amount(it.balance),
                                    )
                                }
                            }
                        },
                    transfers =
                        preview.transfers.map {
                            SettlementPreviewResponse.Transfer(
                                senderTripMemberId = it.senderTripMemberId.toString(),
                                receiverTripMemberId = it.receiverTripMemberId.toString(),
                                currency = it.currency,
                                amount = amount(it.amount),
                            )
                        },
                ),
            ),
        )
    }

    @PostMapping("/{settlementId}/confirm")
    fun confirmSettlement(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @PathVariable settlementId: Long,
        @RequestHeader(LOCK_TOKEN_HEADER) @Pattern(regexp = UUID_PATTERN) lockToken: String,
        @RequestBody request: ConfirmSettlementRequest,
    ): ResponseEntity<ApiResponse<SettlementDetailResponse>> {
        val settlementMethod =
            when (request.settlementMethod) {
                SettlementMethodType.KRW_UNIFIED -> SettlementMethod.SINGLE_CURRENCY
                SettlementMethodType.BY_CURRENCY -> SettlementMethod.BY_CURRENCY
            }
        val settlement =
            confirmSettlementUseCase.confirm(memberId(accessToken), tripId, settlementId, UUID.fromString(lockToken), settlementMethod)

        return ResponseEntity.ok(
            ApiResponse(
                SettlementDetailResponse(
                    settlementId = settlement.settlementId.toString(),
                    tripId = settlement.tripId.toString(),
                    status = settlement.status,
                    settlementMethod = methodType(settlement.settlementMethod),
                    expenseCount = settlement.expenseCount,
                    createdAt = settlement.createdAt,
                    totals =
                        settlement.totals.map {
                            SettlementDetailResponse.Total(currency = it.currency, amount = amount(it.amount))
                        },
                    tripMemberIds = settlement.tripMemberIds.map { it.toString() },
                    transfers =
                        settlement.transfers.map {
                            SettlementDetailResponse.Transfer(
                                transferId = it.transferId.toString(),
                                senderTripMemberId = it.senderTripMemberId.toString(),
                                receiverTripMemberId = it.receiverTripMemberId.toString(),
                                currency = it.currency,
                                amount = amount(it.amount),
                                receivedAt = it.receivedAt,
                                isReceivable = it.isReceivable,
                            )
                        },
                ),
            ),
        )
    }

    @PostMapping("/{settlementId}/cancel")
    fun cancelSettlement(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @PathVariable settlementId: Long,
    ): ResponseEntity<ApiResponse<SettlementCancellationResponse>> {
        val cancellation = cancelSettlementUseCase.cancel(memberId(accessToken), tripId, settlementId)

        return ResponseEntity.ok(
            ApiResponse(
                SettlementCancellationResponse(
                    settlementId = cancellation.settlementId.toString(),
                    status = cancellation.status,
                ),
            ),
        )
    }

    @PostMapping("/{settlementId}/transfers/{transferId}/receipt-confirmation")
    fun confirmTransferReceipt(
        @AuthenticationPrincipal accessToken: Jwt,
        @PathVariable tripId: Long,
        @PathVariable settlementId: Long,
        @PathVariable transferId: Long,
    ): ResponseEntity<ApiResponse<ReceiptConfirmationResponse>> {
        val receipt = receiveTransferUseCase.receive(memberId(accessToken), tripId, settlementId, transferId)

        return ResponseEntity.ok(
            ApiResponse(
                ReceiptConfirmationResponse(
                    transferId = receipt.transferId.toString(),
                    receivedAt = receipt.receivedAt,
                    settlementId = receipt.settlementId.toString(),
                    status = receipt.status,
                ),
            ),
        )
    }

    private fun methodType(settlementMethod: SettlementMethod): SettlementMethodType =
        when (settlementMethod) {
            SettlementMethod.SINGLE_CURRENCY -> SettlementMethodType.KRW_UNIFIED
            SettlementMethod.BY_CURRENCY -> SettlementMethodType.BY_CURRENCY
        }

    /** 금액을 지출 API와 같은 소수점 2자리 문자열로 바꿉니다. 소수 자릿수가 2를 넘는 통화는 없으므로 반올림하지 않습니다. */
    private fun amount(value: BigDecimal): String = value.setScale(2, RoundingMode.UNNECESSARY).toPlainString()

    /** 숫자가 아닌 ID는 어떤 지출도 가리킬 수 없으므로 경로의 숫자 ID와 같이 400으로 거절합니다. */
    private fun id(value: String): Long = value.toLongOrNull() ?: throw BusinessException(CommonErrorCode.INVALID_REQUEST)

    private fun memberId(accessToken: Jwt): Long = checkNotNull(accessToken.subject).toLong()

    companion object {
        private const val LOCK_TOKEN_HEADER = "X-Lock-Token"

        /** 8-4-4-4-12자리 16진수 표기만 받습니다. `UUID.fromString`은 자릿수가 모자란 값도 받으므로 형식을 먼저 확인합니다. */
        private const val UUID_PATTERN = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
    }
}
