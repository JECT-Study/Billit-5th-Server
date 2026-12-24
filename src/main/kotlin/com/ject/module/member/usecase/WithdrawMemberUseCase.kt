package com.ject.module.member.usecase

import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.auth.domain.AuthSessionRepository
import com.ject.module.auth.implement.AppleAuthorizationRevoker
import com.ject.module.auth.usecase.port.KakaoUnlinkPort
import com.ject.module.exchangerate.domain.ManualExchangeRateRepository
import com.ject.module.expense.domain.ExpenseDraftRepository
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.member.domain.MemberRepository
import com.ject.module.member.domain.MemberWithdrawalResult
import com.ject.module.member.domain.WithdrawalReason
import com.ject.module.member.domain.WithdrawalReasonType
import com.ject.module.member.usecase.port.ProfileImageStoragePort
import com.ject.module.notification.domain.NotificationRepository
import com.ject.module.notification.domain.NotificationSettingRepository
import com.ject.module.notification.domain.PushDeviceRepository
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * 가입을 마친 회원의 계정을 탈퇴 처리합니다. 미완료 정산이 있어도 탈퇴할 수 있습니다.
 *
 * 회원, 푸시 토큰, 알림 설정, 알림함, 로그인 세션, 여행 참여 정보, 개인 환율, 완료·취소 정산의 탈퇴 회원과 탈퇴로 바뀌는 비로그인 참여자 기록, 회원이 관리자인 여행과 그 여행의 준비(`DRAFT`), 지출 임시저장본, 탈퇴 사유를 한 트랜잭션으로 커밋합니다.
 * 실패하면 모두 롤백하고 외부 정리도 하지 않습니다.
 * 관련 정산 행은 여행과 여행 참여 정보를 바꾸기 전에 정산 ID 오름차순으로 잠그고, 잠근 뒤의 정산 상태로 지울 기록을 정합니다.
 * 관련 정산 행에는 회원이 관리자인 여행의 `DRAFT`도 들어가므로, 확정이 그 잠금을 기다렸다면 탈퇴가 커밋된 뒤 논리 삭제된 준비를 보고 409로 거절합니다.
 * 애플 연결 해제, 카카오 연결 끊기와 프로필 이미지 삭제는 외부 호출이 DB 트랜잭션을 붙잡지 않도록 커밋 뒤에 하며, 실패해도 탈퇴는 유지합니다.
 * `IN_PROGRESS` 정산의 탈퇴 회원 기록은 남기되, 송금인과 수령인이 모두 탈퇴한 송금 관계는 지웁니다. 삭제한 여행의 발행 정산도 남겨 다른 참여자의 내 정산 목록에 그대로 보입니다.
 */
@Service
class WithdrawMemberUseCase(
    private val memberRepository: MemberRepository,
    private val authSessionRepository: AuthSessionRepository,
    private val pushDeviceRepository: PushDeviceRepository,
    private val notificationSettingRepository: NotificationSettingRepository,
    private val notificationRepository: NotificationRepository,
    private val tripRepository: TripRepository,
    private val manualExchangeRateRepository: ManualExchangeRateRepository,
    private val settlementRepository: SettlementRepository,
    private val expenseRepository: ExpenseRepository,
    private val expenseDraftRepository: ExpenseDraftRepository,
    private val appleAuthorizationRevoker: AppleAuthorizationRevoker,
    private val kakaoUnlinkPort: KakaoUnlinkPort,
    private val profileImageStoragePort: ProfileImageStoragePort,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    /**
     * 1. 회원 행을 잠그고 가입을 마친 회원만 탈퇴로 바꿉니다. 회원이 없거나 이미 탈퇴했으면 401입니다. [joinedBefore]를 지정하면 그 시각이나 그 뒤에 가입을 시작한 회원도 바꾸지 않고 401입니다.
     * 2. 모든 기기의 푸시 토큰, 알림 설정, 알림함 알림과 로그인 세션을 지워 이후 요청을 401로 거절하고 푸시도 보내지 않습니다.
     * 3. 회원과 회원이 관리자인 여행의 비로그인 참여자가 관련된 발행 정산을 잠그고, 그중 완료(`COMPLETED`)·취소(`CANCELED`) 정산에서 그 참여자들의 송금 관계, 부담액과 정산 결과를 지웁니다.
     *    결제한 포함 지출은 정산 상태와 관계없이 남기고, 탈퇴 시각 기준 보관 기간이 지나면 배치가 지웁니다.
     *    비로그인 참여자는 5번에서 탈퇴로 바뀌므로 탈퇴 회원과 같은 기준으로 지웁니다. 정산중(`IN_PROGRESS`) 정산의 기록은 탈퇴 시각 기준 보관 기간이 지나면 배치가 지웁니다.
     *    회원이 관리자인 여행의 `DRAFT`도 함께 잠가, 잠근 뒤에도 `DRAFT`이면 점유한 지출을 풀고 논리 삭제합니다.
     * 4. 회원이 관리자인 여행을 삭제해 다른 참여자도 접근하지 못하게 합니다. 지출과 정산 기록은 남깁니다.
     *    삭제한 여행에 참여자들이 저장한 지출 임시저장본과, 회원이 다른 여행에 저장한 지출 임시저장본을 모두 지웁니다.
     *    지출 임시저장본 생성은 회원 행과 여행 행을 공유 잠금으로 기다리므로, 회원 행을 잠그고 여행을 삭제한 뒤에 지우면 남는 지출 임시저장본이 없습니다.
     *    두 범위를 한 번에 지출 임시저장본 ID 순서로 잠가 지우므로, 서로의 여행에 지출 임시저장본을 저장한 두 관리자가 동시에 탈퇴해도 교착이 나지 않습니다.
     *    참여 정보는 지출 임시저장본을 지운 뒤에 바꿉니다. `expenseDraftId`를 보낸 지출 생성도 지출 임시저장본을 먼저 지우고 참여 정보를 외래 키로 잠가 순서가 같습니다.
     * 5. 회원이 등록한 개인 환율을 지우고, 참여 중이거나 나간 여행의 참여 정보를 탈퇴로 바꾸며 여행방 닉네임을 비웁니다.
     *    삭제한 여행의 비로그인 참여자도 탈퇴로 바꾸고 여행방 닉네임을 비웁니다.
     *    그 뒤 `IN_PROGRESS` 정산에서 회원이나 함께 탈퇴한 비로그인 참여자가 송금인이나 수령인이고 상대방도 이미 탈퇴한 송금 관계를 지웁니다. 상대방이 탈퇴하지 않은 송금 관계와 정산 상태는 그대로입니다.
     * 6. 탈퇴 사유를 회원 ID 없이 탈퇴 날짜와 함께 저장합니다. [otherReasonText]는 기타(`ETC`) 사유에만 남깁니다.
     * 7. 커밋 뒤 애플 연결을 해제하고, 카카오로 가입한 회원이면 카카오 연결을 끊고, 프로필 이미지를 지웁니다.
     */
    fun withdraw(
        memberId: Long,
        reasons: Set<WithdrawalReasonType>,
        otherReasonText: String?,
        joinedBefore: Instant? = null,
    ) {
        val withdrawal = checkNotNull(transactionTemplate.execute { withdrawAccount(memberId, reasons, otherReasonText, joinedBefore) })
        log.info { "event=member_withdrawn memberId=$memberId" }

        revokeAppleAuthorization(memberId)
        withdrawal.kakaoUserId?.let { unlinkKakao(memberId, it) }
        withdrawal.profileImageKey?.let { profileImageStoragePort.delete(it) }
    }

    private fun withdrawAccount(
        memberId: Long,
        reasons: Set<WithdrawalReasonType>,
        otherReasonText: String?,
        joinedBefore: Instant?,
    ): MemberWithdrawalResult {
        val now = clock.instant()
        val withdrawal =
            memberRepository.withdrawIfActive(memberId, now, joinedBefore) ?: throw BusinessException(CommonErrorCode.UNAUTHORIZED)

        // 로그아웃과 푸시 토큰 등록처럼 세션 행을 먼저 잠근 뒤 푸시 토큰을 지워 교착 상태를 막습니다.
        authSessionRepository.lockByMemberId(memberId)
        pushDeviceRepository.deleteByMemberId(memberId)
        notificationSettingRepository.deleteByMemberId(memberId)
        notificationRepository.deleteByMemberId(memberId)
        authSessionRepository.deleteByMemberId(memberId)
        val tripMemberIds = tripRepository.findMemberTrips(memberId).map { it.tripMemberId }
        val administeredTripIds = tripRepository.findAdministeredTripIds(memberId)
        val guestTripMemberIds =
            administeredTripIds.flatMap { tripId ->
                tripRepository.findParticipants(tripId).filter { it.status == TripMemberStatus.GUEST }.map { it.tripMemberId }
            }
        settlementRepository
            .deleteWithdrawnMemberRecords(tripMemberIds + guestTripMemberIds, administeredTripIds, now)
            .forEach { (settlementId, tripId) -> expenseRepository.releaseSettlementOccupation(settlementId, tripId) }
        tripRepository.deleteTrips(administeredTripIds, now)
        expenseDraftRepository.deleteWithdrawnMemberDrafts(memberId, administeredTripIds)
        manualExchangeRateRepository.deleteRecordsByCreators(tripMemberIds)
        tripRepository.withdrawMember(memberId, now)
        tripRepository.withdrawGuests(administeredTripIds, now)
        settlementRepository.deleteTransfersBetweenWithdrawnMembers(tripMemberIds + guestTripMemberIds, now)
        val withdrawalId = UUID.randomUUID()
        memberRepository.saveWithdrawalReasons(
            reasons.map {
                WithdrawalReason(
                    withdrawalId = withdrawalId,
                    reason = it,
                    otherReasonText = if (it == WithdrawalReasonType.ETC) otherReasonText else null,
                    withdrawnOn = now.atZone(SEOUL).toLocalDate(),
                )
            },
        )
        return withdrawal
    }

    /** 애플이 거절하거나 장애이면 저장된 토큰을 남겨 다시 시도할 수 있게 하고 탈퇴는 유지합니다. 토큰이 없으면 애플을 호출하지 않습니다. */
    private fun revokeAppleAuthorization(memberId: Long) {
        try {
            appleAuthorizationRevoker.revoke(memberId)
        } catch (exception: Exception) {
            log.warn(exception) { "event=apple_authorization_revoke_failed memberId=$memberId" }
        }
    }

    /** 카카오가 거절하거나 장애이면 다시 시도하지 않고 탈퇴는 유지합니다. 회원번호는 탈퇴로 지워 다시 시도할 수 없습니다. */
    private fun unlinkKakao(
        memberId: Long,
        kakaoUserId: String,
    ) {
        try {
            kakaoUnlinkPort.unlink(kakaoUserId)
        } catch (_: BusinessException) {
            // 어댑터가 실패 원인을 이미 로그로 남겨 다시 남기지 않습니다.
        } catch (exception: Exception) {
            log.warn(exception) { "event=kakao_unlink_failed memberId=$memberId" }
        }
    }

    companion object {
        private val log = KotlinLogging.logger {}
        private val SEOUL = ZoneId.of("Asia/Seoul")
    }
}
