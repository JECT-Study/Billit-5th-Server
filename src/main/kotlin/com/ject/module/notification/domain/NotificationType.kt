package com.ject.module.notification.domain

/** 알림 종류입니다. 종류마다 받는 회원과 문구는 [NotificationMessage]와 알림 생성 UseCase가 정합니다. */
enum class NotificationType {
    /** 관리자가 송금 관계가 있는 정산을 확정했습니다. */
    SETTLEMENT_REQUESTED,

    /** 관리자가 정산을 취소했습니다. */
    SETTLEMENT_CANCELED,

    /** 수령인이 받았어요를 확정했습니다. */
    TRANSFER_RECEIVED,

    /** 새 지출을 저장했습니다. */
    EXPENSE_CREATED,

    /** 회원이 마케팅 알림을 켜서 광고성 정보 수신에 동의했습니다. 여행과 관계없이 그 회원에게만 보냅니다. */
    MARKETING_AGREED,
}
