package com.ject.module.settlement.implement

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.SettlementCalculation
import org.springframework.stereotype.Component

/**
 * 한 통화의 참여자별 잔액으로 송금 횟수가 가장 적은 송금 관계를 계산합니다. DB를 읽거나 쓰지 않습니다.
 *
 * - 잔액이 0인 참여자를 빼고 여행 참여자 ID 오름차순으로 정렬한 뒤 계산하므로, 입력 순서와 관계없이 결과가 같습니다.
 * - 남은 참여자를 잔액 합이 0이고 서로 겹치지 않는 그룹으로 가장 많이 나눕니다.
 *   참여자가 m명인 그룹은 m - 1번의 송금으로 끝나므로, 송금 횟수는 참여자 수에서 그룹 수를 뺀 값입니다.
 * - 그룹 안에서는 송금인을 보낼 금액이 큰 순으로, 수령인을 받을 금액이 큰 순으로 한 번 정렬하고 앞에서부터 짝짓습니다.
 *   금액이 같으면 여행 참여자 ID가 작은 참여자가 먼저입니다.
 *   두 사람의 남은 금액 중 작은 금액을 보내고, 남은 금액이 0이 된 사람만 다음 사람으로 넘어갑니다. 남은 금액으로 다시 정렬하지 않습니다.
 */
@Component
class TransferCalculator {
    /**
     * [balances]는 여행 참여자 ID별 잔액입니다. 양수는 받을 돈, 음수는 보낼 돈입니다.
     * 합계가 0이 아니거나 잔액이 0이 아닌 참여자가 [MAX_PARTICIPANT_COUNT]명을 넘으면 실패합니다.
     *
     * 송금 관계는 그룹을 찾은 순서, 그룹 안에서는 짝지은 순서로 담습니다. 모든 잔액이 0이면 비어 있습니다.
     */
    fun calculate(
        currency: ExpenseCurrency,
        balances: Map<Long, Long>,
    ): List<SettlementCalculation.Transfer> {
        require(balances.values.sum() == 0L) { "잔액 합계가 0이 아니어서 송금 관계를 계산할 수 없습니다. currency=$currency" }
        val participants =
            balances
                .filterValues { it != 0L }
                .toSortedMap()
                .map { Participant(tripMemberId = it.key, balance = it.value) }
        require(participants.size <= MAX_PARTICIPANT_COUNT) {
            "잔액이 0이 아닌 참여자가 ${MAX_PARTICIPANT_COUNT}명을 넘어 송금 관계를 계산할 수 없습니다. count=${participants.size}"
        }

        return zeroSumGroups(participants).flatMap { transfersInGroup(currency, it) }
    }

    /**
     * 참여자를 잔액 합이 0이고 서로 겹치지 않는 그룹으로 가장 많이 나눕니다. 참여자의 잔액 합계는 0이어야 합니다.
     *
     * 참여자의 부분집합을 비트마스크로 나타냅니다. i번째 비트가 1이면 i번째 참여자가 들어 있습니다.
     * `groupCounts[mask]`는 mask의 참여자로 만들 수 있는 그룹 수의 최댓값입니다.
     * mask에서 한 명을 뺀 부분집합들의 최댓값에, mask 전체의 잔액 합이 0이면 1을 더해 구합니다.
     * 최댓값이 나오는 뺄 참여자를 `removedIndexes[mask]`에 적습니다. 여럿이면 여행 참여자 ID가 가장 작은 참여자입니다.
     */
    private fun zeroSumGroups(participants: List<Participant>): List<List<Participant>> {
        val fullMask = (1 shl participants.size) - 1
        val balanceSums = LongArray(fullMask + 1)
        for (mask in 1..fullMask) {
            val lowestIndex = Integer.numberOfTrailingZeros(mask)
            balanceSums[mask] = balanceSums[mask and (mask - 1)] + participants[lowestIndex].balance
        }

        val groupCounts = IntArray(fullMask + 1)
        val removedIndexes = IntArray(fullMask + 1)
        for (mask in 1..fullMask) {
            var maxGroupCount = -1
            var removedIndex = -1
            for (index in participants.indices) {
                if (mask and (1 shl index) == 0) {
                    continue
                }
                val groupCount = groupCounts[mask xor (1 shl index)]
                if (groupCount > maxGroupCount) {
                    maxGroupCount = groupCount
                    removedIndex = index
                }
            }
            groupCounts[mask] = maxGroupCount + if (balanceSums[mask] == 0L) 1 else 0
            removedIndexes[mask] = removedIndex
        }

        // 전체에서 적어 둔 참여자를 차례로 빼면서, 남은 참여자의 잔액 합이 0이 될 때마다 그동안 뺀 참여자를 한 그룹으로 묶습니다.
        val groups = mutableListOf<List<Participant>>()
        var removedIndexesInGroup = mutableListOf<Int>()
        var mask = fullMask
        while (mask != 0) {
            val removedIndex = removedIndexes[mask]
            removedIndexesInGroup += removedIndex
            mask = mask xor (1 shl removedIndex)
            if (balanceSums[mask] == 0L) {
                groups += removedIndexesInGroup.map { participants[it] }
                removedIndexesInGroup = mutableListOf()
            }
        }
        return groups
    }

    /** 잔액 합이 0인 그룹 안에서 송금인과 수령인을 금액이 큰 순으로, 금액이 같으면 여행 참여자 ID 오름차순으로 짝짓습니다. */
    private fun transfersInGroup(
        currency: ExpenseCurrency,
        group: List<Participant>,
    ): List<SettlementCalculation.Transfer> {
        val receivers = group.filter { it.balance > 0 }.sortedWith(compareBy({ -it.balance }, { it.tripMemberId }))
        val senders = group.filter { it.balance < 0 }.sortedWith(compareBy({ it.balance }, { it.tripMemberId }))
        val receivableAmounts = receivers.map { it.balance }.toLongArray()
        val payableAmounts = senders.map { -it.balance }.toLongArray()

        val transfers = mutableListOf<SettlementCalculation.Transfer>()
        var receiverIndex = 0
        var senderIndex = 0
        while (receiverIndex < receivers.size && senderIndex < senders.size) {
            val amount = minOf(receivableAmounts[receiverIndex], payableAmounts[senderIndex])
            transfers +=
                SettlementCalculation.Transfer(
                    senderTripMemberId = senders[senderIndex].tripMemberId,
                    receiverTripMemberId = receivers[receiverIndex].tripMemberId,
                    currency = currency,
                    amount = amount,
                )
            receivableAmounts[receiverIndex] -= amount
            payableAmounts[senderIndex] -= amount
            if (receivableAmounts[receiverIndex] == 0L) {
                receiverIndex++
            }
            if (payableAmounts[senderIndex] == 0L) {
                senderIndex++
            }
        }
        return transfers
    }

    private class Participant(
        val tripMemberId: Long,
        val balance: Long,
    )

    companion object {
        /** 여행 총인원의 상한과 같습니다. 부분집합마다 값을 두므로 참여자가 한 명 늘 때마다 계산에 쓰는 메모리가 두 배가 됩니다. */
        private const val MAX_PARTICIPANT_COUNT = 10
    }
}
