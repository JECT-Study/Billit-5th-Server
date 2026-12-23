package com.ject.module.member.presentation

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.global.error.ErrorResponse
import com.ject.global.response.ApiResponse
import com.ject.module.member.domain.CompleteRegistrationCommand
import com.ject.module.member.domain.MemberErrorCode
import com.ject.module.member.domain.UpdateOptionalConsentsCommand
import com.ject.module.member.domain.WithdrawalReasonType
import com.ject.module.member.presentation.request.CompleteRegistrationRequest
import com.ject.module.member.presentation.request.UpdateOptionalConsentsRequest
import com.ject.module.member.presentation.request.WithdrawMemberRequest
import com.ject.module.member.presentation.response.MemberProfileResponse
import com.ject.module.member.presentation.response.OptionalConsentsResponse
import com.ject.module.member.presentation.response.ProfileImageResponse
import com.ject.module.member.presentation.response.RegistrationCompletedResponse
import com.ject.module.member.presentation.response.RegistrationInfoResponse
import com.ject.module.member.presentation.response.RegistrationStatus
import com.ject.module.member.presentation.response.WithdrawalPreviewResponse
import com.ject.module.member.usecase.ChangeProfileImageUseCase
import com.ject.module.member.usecase.CompleteRegistrationUseCase
import com.ject.module.member.usecase.GetMyProfileUseCase
import com.ject.module.member.usecase.GetOptionalConsentsUseCase
import com.ject.module.member.usecase.GetRegistrationUseCase
import com.ject.module.member.usecase.GetWithdrawalPreviewUseCase
import com.ject.module.member.usecase.UpdateOptionalConsentsUseCase
import com.ject.module.member.usecase.WithdrawMemberUseCase
import jakarta.validation.Valid
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartFile

/** 회원 API입니다. 가입 API 두 개는 가입 전용 토큰으로, 내 프로필 조회, 프로필 이미지 변경, 선택 동의 조회와 변경, 탈퇴 영향 조회와 회원 탈퇴는 회원용 Access Token으로 호출합니다. */
@RestController
@RequestMapping("/api/v1")
class MemberController(
    private val getRegistrationUseCase: GetRegistrationUseCase,
    private val completeRegistrationUseCase: CompleteRegistrationUseCase,
    private val getMyProfileUseCase: GetMyProfileUseCase,
    private val getWithdrawalPreviewUseCase: GetWithdrawalPreviewUseCase,
    private val withdrawMemberUseCase: WithdrawMemberUseCase,
    private val changeProfileImageUseCase: ChangeProfileImageUseCase,
    private val getOptionalConsentsUseCase: GetOptionalConsentsUseCase,
    private val updateOptionalConsentsUseCase: UpdateOptionalConsentsUseCase,
) {
    @GetMapping("/me/registration")
    fun getRegistration(
        @AuthenticationPrincipal registrationToken: Jwt,
    ): ApiResponse<RegistrationInfoResponse> {
        val registration = getRegistrationUseCase.get(memberId(registrationToken))

        return ApiResponse(
            RegistrationInfoResponse(
                status = RegistrationStatus.SIGNING_UP,
                terms =
                    registration.terms.map {
                        RegistrationInfoResponse.Terms(
                            termsId = it.policyId.toString(),
                            title = it.title,
                            isRequired = it.isRequired,
                            contentUrl = it.contentUrl,
                        )
                    },
            ),
        )
    }

    @PostMapping("/me/registration")
    fun completeRegistration(
        @AuthenticationPrincipal registrationToken: Jwt,
        @Valid @RequestBody request: CompleteRegistrationRequest,
    ): ApiResponse<RegistrationCompletedResponse> {
        val command =
            CompleteRegistrationCommand(
                agreements =
                    request.agreements.map {
                        CompleteRegistrationCommand.PolicyAgreement(policyId = it.termsId.toLong(), agreed = checkNotNull(it.isAgreed))
                    },
                platform = request.platform,
                appVersion = request.appVersion,
            )

        val tokens = completeRegistrationUseCase.complete(memberId(registrationToken), command)

        return ApiResponse(RegistrationCompletedResponse(accessToken = tokens.accessToken, refreshToken = tokens.refreshToken))
    }

    @GetMapping("/me")
    fun getMyProfile(
        @AuthenticationPrincipal accessToken: Jwt,
    ): ApiResponse<MemberProfileResponse> {
        val profile = getMyProfileUseCase.get(memberId(accessToken))

        return ApiResponse(
            MemberProfileResponse(
                memberId = profile.memberId.toString(),
                nickname = profile.nickname,
                profileImageUrl = profile.profileImageUrl,
                socialProvider = profile.socialProvider,
            ),
        )
    }

    @GetMapping("/me/withdrawal-preview")
    fun getWithdrawalPreview(
        @AuthenticationPrincipal accessToken: Jwt,
    ): ApiResponse<WithdrawalPreviewResponse> {
        val preview = getWithdrawalPreviewUseCase.get(memberId(accessToken))

        return ApiResponse(
            WithdrawalPreviewResponse(
                incompleteTrips =
                    preview.incompleteTrips.map {
                        WithdrawalPreviewResponse.IncompleteTrip(
                            tripId = it.tripId.toString(),
                            tripName = it.tripName,
                            incompleteTransferCount = it.incompleteTransferCount,
                        )
                    },
                affectedCreatedTripIds = preview.affectedCreatedTripIds.map { it.toString() },
            ),
        )
    }

    /** 같은 사유를 두 번 보내거나, 기타(`ETC`)를 고르지 않고 기타 입력을 보내면 400입니다. */
    @PostMapping("/me/withdrawal")
    fun withdraw(
        @AuthenticationPrincipal accessToken: Jwt,
        @Valid @RequestBody request: WithdrawMemberRequest,
    ): ResponseEntity<Void> {
        val reasons = request.reasons.toSet()
        if (reasons.size != request.reasons.size || (request.otherReasonText != null && WithdrawalReasonType.ETC !in reasons)) {
            throw BusinessException(CommonErrorCode.INVALID_REQUEST)
        }

        withdrawMemberUseCase.withdraw(memberId(accessToken), reasons, request.otherReasonText)

        return ResponseEntity.noContent().build()
    }

    @PutMapping("/me/profile-image", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun changeProfileImage(
        @AuthenticationPrincipal accessToken: Jwt,
        @RequestPart("image") image: MultipartFile,
    ): ApiResponse<ProfileImageResponse> {
        val profileImageUrl = changeProfileImageUseCase.change(memberId(accessToken), image.bytes)

        return ApiResponse(ProfileImageResponse(profileImageUrl = profileImageUrl))
    }

    @GetMapping("/me/optional-consents")
    fun getOptionalConsents(
        @AuthenticationPrincipal accessToken: Jwt,
    ): ApiResponse<OptionalConsentsResponse> =
        ApiResponse(OptionalConsentsResponse.from(getOptionalConsentsUseCase.get(memberId(accessToken))))

    @PatchMapping("/me/optional-consents")
    fun updateOptionalConsents(
        @AuthenticationPrincipal accessToken: Jwt,
        @Valid @RequestBody request: UpdateOptionalConsentsRequest,
    ): ApiResponse<OptionalConsentsResponse> {
        val result =
            updateOptionalConsentsUseCase.update(
                memberId(accessToken),
                UpdateOptionalConsentsCommand(
                    overseasTransferAgreed = request.isOverseasTransferAgreed,
                    usageAnalyticsAgreed = request.isUsageAnalyticsAgreed,
                    errorAnalyticsAgreed = request.isErrorAnalyticsAgreed,
                    platform = request.platform,
                    appVersion = request.appVersion,
                ),
            )

        return ApiResponse(OptionalConsentsResponse.from(result))
    }

    /** multipart를 늦게 읽도록(`resolve-lazily`) 설정해, 서버 업로드 상한(15MB)을 넘으면 이 Controller의 인자를 읽을 때 이 예외가 납니다. */
    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun handleProfileImageTooLarge(): ResponseEntity<ErrorResponse> =
        ResponseEntity
            .status(MemberErrorCode.PROFILE_IMAGE_TOO_LARGE.status)
            .body(ErrorResponse.from(MemberErrorCode.PROFILE_IMAGE_TOO_LARGE))

    private fun memberId(registrationToken: Jwt): Long = checkNotNull(registrationToken.subject).toLong()
}
