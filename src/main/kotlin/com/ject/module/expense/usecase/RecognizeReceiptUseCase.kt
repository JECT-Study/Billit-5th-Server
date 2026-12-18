package com.ject.module.expense.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseErrorCode
import com.ject.module.expense.domain.ReceiptImageType
import com.ject.module.expense.domain.ReceiptRecognitionResult
import com.ject.module.expense.domain.SplitType
import com.ject.module.expense.usecase.port.ReceiptRecognitionPort
import com.ject.module.member.domain.MemberRepository
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import com.ject.module.trip.domain.TripStatus
import org.springframework.stereotype.Service
import java.math.BigDecimal

/**
 * 확정된 여행에 참여 중인 회원이 영수증 한 장에서 지출 입력값을 읽습니다. 인식만 하고 지출은 저장하지 않습니다.
 *
 * 외부 인식을 기다리는 동안 DB 트랜잭션을 열어 두지 않도록 트랜잭션 없이 실행합니다. 이미지는 메모리에서만 다루고 저장하거나 로그에 남기지 않습니다.
 */
@Service
class RecognizeReceiptUseCase(
    private val tripRepository: TripRepository,
    private val memberRepository: MemberRepository,
    private val receiptRecognitionPort: ReceiptRecognitionPort,
) {
    /**
     * 1. 이미지가 JPEG, PNG, HEIC, WEBP 중 요청한 형식이 아니거나 내용이 그 형식이 아니면 415 `EXPENSE_RECEIPT_UNSUPPORTED`입니다.
     * 2. 여행이 없거나 삭제됐으면 404, 요청한 회원이 참여 중(`MEMBER`)이 아니면 403, 확정 전 여행이면 409 `EXPENSE_TRIP_NOT_CONFIRMED`입니다.
     * 3. 회원이 영수증 인식을 위한 개인정보 국외 이전에 동의하지 않았거나 철회했으면 이미지를 외부 인식 서비스로 보내지 않고 403 `EXPENSE_RECEIPT_CONSENT_REQUIRED`입니다.
     * 4. 인식 실패는 [ReceiptRecognitionPort]를 따릅니다.
     * 5. 0 미만이거나 정수부가 10자리를 넘거나 소수점 이하가 2자리를 넘는 금액은 읽지 못한 값(`null`)으로 바꿉니다.
     * 6. 지출명은 앞 20자, 품목명은 앞 50자, 품목 원문 이름은 앞 100자까지만 남깁니다. 길이는 지출 입력 검증과 같이 UTF-16 단위로 셉니다. 인식 엔진이 길이 기준을 지키지 않아도 지출 입력의 최대 길이를 넘지 않게 합니다.
     * 7. 전체 1/N이면 품목을 비우고 전체 할인은 읽었어도 `null`입니다. 전체 1/N 지출은 할인을 받지 않고 할인을 모두 적용한 결제 총금액만 받기 때문입니다.
     *
     * 결제 총금액은 영수증에서 읽은 값 그대로이며 할인으로 다시 계산하지 않습니다.
     */
    fun recognize(
        memberId: Long,
        tripId: Long,
        splitType: SplitType,
        image: ByteArray,
        mediaType: String?,
    ): ReceiptRecognitionResult {
        val imageType = ReceiptImageType.of(mediaType, image) ?: throw BusinessException(ExpenseErrorCode.RECEIPT_UNSUPPORTED)
        val tripStatus = tripRepository.findTripStatus(tripId) ?: throw BusinessException(CommonErrorCode.NOT_FOUND)
        if (tripRepository.findParticipants(tripId).none { it.memberId == memberId && it.status == TripMemberStatus.MEMBER }) {
            throw BusinessException(CommonErrorCode.FORBIDDEN)
        }
        if (tripStatus != TripStatus.CONFIRMED) {
            throw BusinessException(ExpenseErrorCode.TRIP_NOT_CONFIRMED)
        }

        if (!memberRepository.isOcrAgreed(memberId)) {
            throw BusinessException(ExpenseErrorCode.RECEIPT_CONSENT_REQUIRED)
        }

        val recognized = receiptRecognitionPort.recognize(image, imageType.mediaType)
        val items =
            recognized.items.map {
                ReceiptRecognitionResult.Item(
                    name = it.name?.let { name -> truncate(name, ITEM_NAME_MAX_LENGTH) },
                    originalName = it.originalName?.let { name -> truncate(name, ITEM_ORIGINAL_NAME_MAX_LENGTH) },
                    amount = amount(it.amount),
                    discountAmount = amount(it.discountAmount),
                )
            }

        return recognized.copy(
            name = recognized.name?.let { truncate(it, EXPENSE_NAME_MAX_LENGTH) },
            amount = amount(recognized.amount),
            discountAmount = if (splitType == SplitType.ITEM) amount(recognized.discountAmount) else null,
            items = if (splitType == SplitType.ITEM) items else emptyList(),
        )
    }

    /** 지출 금액으로 받을 수 있는 값을 소수점 이하 2자리로 맞춥니다. 받을 수 없으면 `null`입니다. */
    private fun amount(value: BigDecimal?): BigDecimal? =
        value?.takeIf { it.signum() >= 0 && it < AMOUNT_LIMIT && it.stripTrailingZeros().scale() <= 2 }?.setScale(2)

    /** 지출 입력 검증(`@Size`)과 같이 UTF-16 단위로 세어 자르고, 서로게이트 쌍은 쪼개지 않습니다. */
    private fun truncate(
        value: String,
        maxLength: Int,
    ): String {
        if (value.length <= maxLength) {
            return value
        }
        val end = if (Character.isHighSurrogate(value[maxLength - 1])) maxLength - 1 else maxLength
        return value.substring(0, end)
    }

    companion object {
        private const val EXPENSE_NAME_MAX_LENGTH = 20
        private const val ITEM_NAME_MAX_LENGTH = 50
        private const val ITEM_ORIGINAL_NAME_MAX_LENGTH = 100

        /** 지출 금액의 상한(미포함)입니다. 정수부는 10자리까지 받습니다. */
        private val AMOUNT_LIMIT = BigDecimal("10000000000")
    }
}
