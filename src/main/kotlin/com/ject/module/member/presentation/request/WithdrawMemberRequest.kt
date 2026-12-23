package com.ject.module.member.presentation.request

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.ject.module.member.domain.WithdrawalReasonType
import jakarta.validation.constraints.Size

/**
 * 회원 탈퇴 요청입니다.
 *
 * 탈퇴 사유는 선택 사항이라 [reasons]는 빈 목록이어도 되지만 생략하거나 `null`이면 거절합니다. 목록 안의 `null`도 받지 않습니다.
 * [otherReasonText]는 기타(`ETC`)를 고른 경우에만 1~100자로 보낼 수 있습니다.
 */
data class WithdrawMemberRequest(
    @param:JsonSetter(contentNulls = Nulls.FAIL)
    val reasons: List<WithdrawalReasonType>,
    @field:Size(min = 1, max = OTHER_REASON_TEXT_MAX_LENGTH)
    val otherReasonText: String?,
) {
    companion object {
        /** 탈퇴 사유 화면의 기타 입력 최대 길이입니다. */
        private const val OTHER_REASON_TEXT_MAX_LENGTH = 100
    }
}
