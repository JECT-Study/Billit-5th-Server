package com.ject.module.notification.usecase

import com.ject.module.notification.domain.PushDeviceRepository
import com.ject.module.notification.domain.PushTicket
import com.ject.module.notification.domain.PushTicketRepository
import com.ject.module.notification.usecase.port.PushSendPort
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/** 발송한 푸시의 영수증으로 실제 전달 결과를 확인하고, 쓸 수 없는 토큰을 지웁니다. */
@Service
class CheckPushReceiptsUseCase(
    private val pushTicketRepository: PushTicketRepository,
    private val pushDeviceRepository: PushDeviceRepository,
    private val pushSendPort: PushSendPort,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    /**
     * 1. 만든 지 [PushTicket.RECEIPT_RETENTION]이 지난 티켓은 영수증을 받을 수 없으므로 지웁니다.
     * 2. 만든 지 [PushTicket.RECEIPT_DELAY]가 지난 티켓을 [BATCH_SIZE]건씩 티켓 ID 순서로 읽어 영수증을 요청합니다.
     * 3. 영수증이 `DeviceNotRegistered`이면 그 토큰을 지우고, 그 밖의 오류는 오류 로그를 남깁니다. 영수증을 받은 티켓은 결과와 관계없이 지웁니다.
     *
     * 영수증이 아직 없거나 조회에 실패한 티켓은 남겨 두고 다음 실행에서 다시 확인합니다. 영수증 요청은 트랜잭션 밖에서 보내고, 묶음마다 결과를 한 트랜잭션으로 반영합니다.
     */
    fun check() {
        val now = clock.instant()
        transactionTemplate.executeWithoutResult { pushTicketRepository.deleteCreatedBefore(now.minus(PushTicket.RECEIPT_RETENTION)) }

        val before = now.minus(PushTicket.RECEIPT_DELAY)
        var afterId: String? = null
        while (true) {
            val tickets = pushTicketRepository.findCreatedBefore(before, afterId, BATCH_SIZE)
            if (tickets.isEmpty()) {
                return
            }
            val receipts = pushSendPort.getReceipts(tickets.map { it.id })
            transactionTemplate.executeWithoutResult {
                tickets.filter { receipts[it.id]?.isDeviceNotRegistered == true }.forEach {
                    pushDeviceRepository.deleteUnregistered(it.pushToken, it.createdAt)
                }
                pushTicketRepository.deleteByIds(receipts.keys)
            }
            log.info {
                "event=push_receipts_checked tickets=${tickets.size} receipts=${receipts.size} " +
                    "delivered=${receipts.values.count { it.error == null }} " +
                    "deviceNotRegistered=${receipts.values.count { it.isDeviceNotRegistered }}"
            }
            receipts.values
                .filter { it.error != null && !it.isDeviceNotRegistered }
                .groupingBy { it.error to it.message }
                .eachCount()
                .forEach { (failure, count) ->
                    log.error { "event=push_receipt_failed error=${failure.first} count=$count message=${failure.second}" }
                }
            afterId = tickets.last().id
        }
    }

    companion object {
        private val log = KotlinLogging.logger {}

        /** Expo가 영수증 요청 한 번에 받는 티켓 수의 상한입니다. */
        private const val BATCH_SIZE = 1_000
    }
}
