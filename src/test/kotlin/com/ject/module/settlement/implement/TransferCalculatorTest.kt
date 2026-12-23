package com.ject.module.settlement.implement

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.SettlementCalculation
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import java.util.Random
import kotlin.math.sign

class TransferCalculatorTest :
    FunSpec({
        val calculator = TransferCalculator()

        test("큰 금액부터 차례로 짝지으면 4건인 잔액도 가장 적은 3건으로 송금한다") {
            // given
            // 그룹으로 나누지 않고 큰 금액부터 짝지으면 3→1 4원, 4→1 2원, 4→2 1원, 5→2 3원으로 4건입니다.
            val balances = mapOf(1L to 6L, 2L to 4L, 3L to -4L, 4L to -3L, 5L to -3L)

            // when
            val transfers = calculator.calculate(ExpenseCurrency.KRW, balances)

            // then
            // 참여자 1, 4, 5의 잔액 합과 참여자 2, 3의 잔액 합이 각각 0입니다.
            transfers shouldBe
                listOf(
                    transfer(senderTripMemberId = 4, receiverTripMemberId = 1, amount = 3),
                    transfer(senderTripMemberId = 5, receiverTripMemberId = 1, amount = 3),
                    transfer(senderTripMemberId = 3, receiverTripMemberId = 2, amount = 4),
                )
        }

        test("잔액이 같으면 여행 참여자 ID가 작은 참여자부터 짝지어 서연이 민지에게, 도윤이 지훈에게 보낸다") {
            // given
            val balances = mapOf(MINJI to 5000L, JIHUN to 5000L, SEOYEON to -5000L, DOYUN to -5000L)

            // when
            val transfers = calculator.calculate(ExpenseCurrency.KRW, balances)

            // then
            transfers shouldBe listOf(transfer(SEOYEON, MINJI, 5000), transfer(DOYUN, JIHUN, 5000))
        }

        test("송금인이 한 명이면 받을 금액이 큰 수령인부터 30,000원과 20,000원을 나눠 보낸다") {
            // given
            val balances = mapOf(1L to 30000L, 2L to 20000L, 3L to -50000L)

            // when
            val transfers = calculator.calculate(ExpenseCurrency.KRW, balances)

            // then
            transfers shouldBe
                listOf(
                    transfer(senderTripMemberId = 3, receiverTripMemberId = 1, amount = 30000),
                    transfer(senderTripMemberId = 3, receiverTripMemberId = 2, amount = 20000),
                )
        }

        test("송금인이 한 명이고 받을 금액이 같으면 여행 참여자 ID가 작은 수령인부터 보낸다") {
            // given
            val balances = mapOf(MINJI to 5000L, JIHUN to 5000L, SEOYEON to -10000L)

            // when
            val transfers = calculator.calculate(ExpenseCurrency.KRW, balances)

            // then
            transfers shouldBe listOf(transfer(SEOYEON, MINJI, 5000), transfer(SEOYEON, JIHUN, 5000))
        }

        test("잔액이 큰 순으로 짝짓고, 보내거나 받고 남은 금액이 작아져도 순서를 바꾸지 않는다") {
            // given
            val balances = mapOf(1L to 9000L, 2L to 10000L, 3L to -5000L, 4L to -6000L, 5L to -8000L)

            // when
            val transfers = calculator.calculate(ExpenseCurrency.KRW, balances)

            // then
            // 참여자 2는 8,000원을 받으면 2,000원이 남아 참여자 1의 9,000원보다 작지만, 먼저 다 받습니다.
            transfers shouldBe
                listOf(
                    transfer(senderTripMemberId = 5, receiverTripMemberId = 2, amount = 8000),
                    transfer(senderTripMemberId = 4, receiverTripMemberId = 2, amount = 2000),
                    transfer(senderTripMemberId = 4, receiverTripMemberId = 1, amount = 4000),
                    transfer(senderTripMemberId = 3, receiverTripMemberId = 1, amount = 5000),
                )
        }

        test("정책서 예시: 민지 +50,000원, 지훈 -10,000원, 서연 -40,000원이면 서연이 40,000원, 지훈이 10,000원을 민지에게 보낸다") {
            // given
            val balances = mapOf(MINJI to 50000L, JIHUN to -10000L, SEOYEON to -40000L)

            // when
            val transfers = calculator.calculate(ExpenseCurrency.KRW, balances)

            // then
            // 보낼 금액이 큰 서연이 먼저입니다.
            transfers shouldBe listOf(transfer(SEOYEON, MINJI, 40000), transfer(JIHUN, MINJI, 10000))
        }

        test("잔액이 0원인 참여자는 송금 관계에 넣지 않고, 모든 잔액이 0원이면 송금 관계가 없다") {
            // given
            val balancesWithZero = mapOf(MINJI to 7000L, JIHUN to 0L, SEOYEON to -7000L)
            val zeroBalances = mapOf(MINJI to 0L, JIHUN to 0L, SEOYEON to 0L)

            // when
            val transfers = calculator.calculate(ExpenseCurrency.KRW, balancesWithZero)
            val transfersOfZeroBalances = calculator.calculate(ExpenseCurrency.KRW, zeroBalances)

            // then
            assertSoftly {
                transfers shouldBe listOf(transfer(SEOYEON, MINJI, 7000))
                transfersOfZeroBalances shouldBe emptyList()
            }
        }

        test("잔액의 입력 순서를 바꿔도 송금 관계가 같다") {
            // given
            val balances = linkedMapOf(DOYUN to -5000L, JIHUN to 5000L, SEOYEON to -5000L, MINJI to 5000L)

            // when
            val transfers = calculator.calculate(ExpenseCurrency.KRW, balances)

            // then
            transfers shouldBe listOf(transfer(SEOYEON, MINJI, 5000), transfer(DOYUN, JIHUN, 5000))
        }

        test("잔액 합계가 0이 아니면 실패한다") {
            // given
            val balances = mapOf(MINJI to 5000L, JIHUN to -4999L)

            // when
            val failure = shouldThrow<IllegalArgumentException> { calculator.calculate(ExpenseCurrency.KRW, balances) }

            // then
            failure.message shouldBe "잔액 합계가 0이 아니어서 송금 관계를 계산할 수 없습니다. currency=KRW"
        }

        test("잔액이 0원이 아닌 참여자가 10명이면 송금 관계를 계산하고 11명이면 실패한다") {
            // given
            // 잔액이 0원인 참여자 11은 인원에 넣지 않습니다.
            val tenBalances = (1L..9L).associateWith { -1000L } + mapOf(10L to 9000L, 11L to 0L)
            val elevenBalances = (1L..10L).associateWith { -1000L } + mapOf(11L to 10000L)

            // when
            val transfers = calculator.calculate(ExpenseCurrency.KRW, tenBalances)
            val failure = shouldThrow<IllegalArgumentException> { calculator.calculate(ExpenseCurrency.KRW, elevenBalances) }

            // then
            assertSoftly {
                transfers shouldBe (1L..9L).map { transfer(senderTripMemberId = it, receiverTripMemberId = 10, amount = 1000) }
                failure.message shouldBe "잔액이 0이 아닌 참여자가 10명을 넘어 송금 관계를 계산할 수 없습니다. count=11"
            }
        }

        test("참여자 2~7명의 무작위 잔액 1,000건에서 송금 횟수가 가장 적고, 모두 송금하면 잔액이 0원이 된다") {
            // given
            // 잔액을 -9~9원으로 좁혀 합이 0인 그룹이 자주 생기게 하고, 마지막 참여자의 잔액으로 합계를 0에 맞춥니다.
            val random = Random(121)
            val cases =
                List(1000) {
                    val participantCount = 2 + random.nextInt(6)
                    val balances = LongArray(participantCount) { random.nextInt(19) - 9L }
                    balances[participantCount - 1] = -balances.take(participantCount - 1).sum()
                    balances.withIndex().associate { it.index + 1L to it.value }
                }

            // when
            val results = cases.map { calculator.calculate(ExpenseCurrency.KRW, it) }

            // then
            for ((balances, transfers) in cases.zip(results)) {
                withClue("balances=$balances transfers=$transfers") {
                    val remainingBalances = balances.toMutableMap()
                    for (transfer in transfers) {
                        remainingBalances.merge(transfer.senderTripMemberId, transfer.amount, Long::plus)
                        remainingBalances.merge(transfer.receiverTripMemberId, -transfer.amount, Long::plus)
                    }

                    transfers.size shouldBe minTransferCount(balances.values.toLongArray())
                    transfers.count { it.amount <= 0 } shouldBe 0
                    remainingBalances.values.count { it != 0L } shouldBe 0
                }
            }
            // 한 그룹으로만 풀리는 사례만 있으면 그룹 나누기를 검증하지 못하므로, 그룹이 둘 이상인 사례가 있는지 확인합니다.
            cases.zip(results).count { (balances, transfers) ->
                transfers.size < balances.values.count { it != 0L } - 1
            } shouldBeGreaterThan
                0
        }
    }) {
    private companion object {
        const val MINJI = 1L
        const val JIHUN = 2L
        const val SEOYEON = 3L
        const val DOYUN = 4L

        fun transfer(
            senderTripMemberId: Long,
            receiverTripMemberId: Long,
            amount: Long,
        ): SettlementCalculation.Transfer =
            SettlementCalculation.Transfer(
                senderTripMemberId = senderTripMemberId,
                receiverTripMemberId = receiverTripMemberId,
                currency = ExpenseCurrency.KRW,
                amount = amount,
            )

        /**
         * 모든 잔액을 0으로 만드는 송금 횟수의 최솟값을 완전 탐색으로 구합니다. 그룹을 나누는 계산과 다른 방법으로 구해 서로 대조합니다.
         *
         * 잔액이 남은 첫 참여자의 잔액 전부를 부호가 반대인 뒤쪽 참여자 한 명에게 넘기는 모든 경우를 시도하고, 가장 적은 횟수를 고릅니다.
         */
        fun minTransferCount(
            balances: LongArray,
            start: Int = 0,
        ): Int {
            var first = start
            while (first < balances.size && balances[first] == 0L) {
                first++
            }
            if (first == balances.size) {
                return 0
            }
            var minCount = Int.MAX_VALUE
            for (other in first + 1 until balances.size) {
                if (balances[first].sign * balances[other].sign < 0) {
                    balances[other] += balances[first]
                    minCount = minOf(minCount, 1 + minTransferCount(balances, first + 1))
                    balances[other] -= balances[first]
                }
            }
            return minCount
        }
    }
}
