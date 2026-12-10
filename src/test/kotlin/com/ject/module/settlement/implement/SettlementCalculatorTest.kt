package com.ject.module.settlement.implement

import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.settlement.domain.SettlementCalculation
import com.ject.module.settlement.domain.SettlementMethod
import com.ject.module.settlement.domain.SettlementTargetExpense
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class SettlementCalculatorTest :
    FunSpec({
        val calculator = SettlementCalculator(TransferCalculator())

        test("설계서 예시: 민지가 90,000원을, 지훈이 30,000원을 결제하고 셋이 똑같이 부담하면 서연이 40,000원, 지훈이 10,000원을 민지에게 보낸다") {
            // given
            val expenses =
                listOf(
                    krwExpense(101, 90000, MINJI, krwShare(MINJI, 30000), krwShare(JIHUN, 30000), krwShare(SEOYEON, 30000)),
                    krwExpense(102, 30000, JIHUN, krwShare(MINJI, 10000), krwShare(JIHUN, 10000), krwShare(SEOYEON, 10000)),
                )

            // when
            val result = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            assertSoftly {
                result.totals shouldBe
                    listOf(SettlementCalculation.Total(ExpenseCurrency.KRW, amount = 120000, krwAmount = 120000, expenseCount = 2))
                result.balances shouldBe
                    listOf(
                        balance(MINJI, ExpenseCurrency.KRW, paidAmount = 90000, shareAmount = 40000, balance = 50000),
                        balance(JIHUN, ExpenseCurrency.KRW, paidAmount = 30000, shareAmount = 40000, balance = -10000),
                        balance(SEOYEON, ExpenseCurrency.KRW, paidAmount = 0, shareAmount = 40000, balance = -40000),
                    )
                result.transfers shouldBe
                    listOf(
                        transfer(SEOYEON, MINJI, ExpenseCurrency.KRW, 40000),
                        transfer(JIHUN, MINJI, ExpenseCurrency.KRW, 10000),
                    )
            }
        }

        test("모든 참여자의 잔액이 0원이면 송금 관계는 없고 잔액 목록에는 참여자가 남는다") {
            // given
            val expenses =
                listOf(
                    krwExpense(101, 10000, MINJI, krwShare(MINJI, 5000), krwShare(JIHUN, 5000)),
                    krwExpense(102, 10000, JIHUN, krwShare(MINJI, 5000), krwShare(JIHUN, 5000)),
                )

            // when
            val result = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            assertSoftly {
                result.totals shouldBe
                    listOf(SettlementCalculation.Total(ExpenseCurrency.KRW, amount = 20000, krwAmount = 20000, expenseCount = 2))
                result.balances shouldBe
                    listOf(
                        balance(MINJI, ExpenseCurrency.KRW, paidAmount = 10000, shareAmount = 10000, balance = 0),
                        balance(JIHUN, ExpenseCurrency.KRW, paidAmount = 10000, shareAmount = 10000, balance = 0),
                    )
                result.transfers shouldBe emptyList()
            }
        }

        test("원화 통합이면 지선의 부담액을 JPY 3,000엔, USD 25.00달러, KRW 7,500원으로 나눠 담고 원화 부담액 합계는 70,000원이다") {
            // given
            // 지선의 JPY 부담액은 두 지출의 1,000엔(9,000원)과 2,000엔(18,500원)을 더한 3,000엔(27,500원)입니다.
            val expenses =
                listOf(
                    expense(
                        101,
                        ExpenseCurrency.JPY,
                        amount = 2000,
                        krwAmount = 18000,
                        MINJI,
                        share(MINJI, amount = 1000, krwAmount = 9000),
                        share(JISEON, amount = 1000, krwAmount = 9000),
                    ),
                    expense(
                        102,
                        ExpenseCurrency.JPY,
                        amount = 2000,
                        krwAmount = 18500,
                        MINJI,
                        share(JISEON, amount = 2000, krwAmount = 18500),
                    ),
                    expense(
                        103,
                        ExpenseCurrency.USD,
                        amount = 5000,
                        krwAmount = 70000,
                        MINJI,
                        share(MINJI, amount = 2500, krwAmount = 35000),
                        share(JISEON, amount = 2500, krwAmount = 35000),
                    ),
                    krwExpense(104, 15000, JISEON, krwShare(MINJI, 7500), krwShare(JISEON, 7500)),
                )

            // when
            val result = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            assertSoftly {
                result.totals shouldBe
                    listOf(SettlementCalculation.Total(ExpenseCurrency.KRW, amount = 121500, krwAmount = 121500, expenseCount = 4))
                result.balances shouldBe
                    listOf(
                        balance(MINJI, ExpenseCurrency.KRW, paidAmount = 106500, shareAmount = 51500, balance = 55000),
                        balance(JISEON, ExpenseCurrency.KRW, paidAmount = 15000, shareAmount = 70000, balance = -55000),
                    )
                result.shares shouldBe
                    listOf(
                        SettlementCalculation.Share(MINJI, ExpenseCurrency.KRW, amount = 7500, krwAmount = 7500),
                        SettlementCalculation.Share(MINJI, ExpenseCurrency.JPY, amount = 1000, krwAmount = 9000),
                        SettlementCalculation.Share(MINJI, ExpenseCurrency.USD, amount = 2500, krwAmount = 35000),
                        SettlementCalculation.Share(JISEON, ExpenseCurrency.KRW, amount = 7500, krwAmount = 7500),
                        SettlementCalculation.Share(JISEON, ExpenseCurrency.JPY, amount = 3000, krwAmount = 27500),
                        SettlementCalculation.Share(JISEON, ExpenseCurrency.USD, amount = 2500, krwAmount = 35000),
                    )
                result.transfers shouldBe listOf(transfer(JISEON, MINJI, ExpenseCurrency.KRW, 55000))
            }
        }

        test("통화별 정산은 통화끼리 상계하지 않아, 원화 통합이면 잔액이 0원인 두 사람도 통화마다 송금한다") {
            // given
            // 민지가 낸 10,000엔은 100,000원이라 지훈이 낸 100,000원과 원화로는 서로 같습니다.
            val expenses =
                listOf(
                    expense(
                        101,
                        ExpenseCurrency.JPY,
                        amount = 10000,
                        krwAmount = 100000,
                        MINJI,
                        share(MINJI, amount = 5000, krwAmount = 50000),
                        share(JIHUN, amount = 5000, krwAmount = 50000),
                    ),
                    krwExpense(102, 100000, JIHUN, krwShare(MINJI, 50000), krwShare(JIHUN, 50000)),
                )

            // when
            val byCurrency = calculator.calculate(SettlementMethod.BY_CURRENCY, expenses)
            val singleCurrency = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            assertSoftly {
                byCurrency.totals shouldBe
                    listOf(
                        SettlementCalculation.Total(ExpenseCurrency.KRW, amount = 100000, krwAmount = 100000, expenseCount = 1),
                        SettlementCalculation.Total(ExpenseCurrency.JPY, amount = 10000, krwAmount = 100000, expenseCount = 1),
                    )
                byCurrency.balances shouldBe
                    listOf(
                        balance(MINJI, ExpenseCurrency.KRW, paidAmount = 0, shareAmount = 50000, balance = -50000),
                        balance(MINJI, ExpenseCurrency.JPY, paidAmount = 10000, shareAmount = 5000, balance = 5000),
                        balance(JIHUN, ExpenseCurrency.KRW, paidAmount = 100000, shareAmount = 50000, balance = 50000),
                        balance(JIHUN, ExpenseCurrency.JPY, paidAmount = 0, shareAmount = 5000, balance = -5000),
                    )
                byCurrency.shares shouldBe emptyList()
                byCurrency.transfers shouldBe
                    listOf(
                        transfer(MINJI, JIHUN, ExpenseCurrency.KRW, 50000),
                        transfer(JIHUN, MINJI, ExpenseCurrency.JPY, 5000),
                    )
                singleCurrency.balances shouldBe
                    listOf(
                        balance(MINJI, ExpenseCurrency.KRW, paidAmount = 100000, shareAmount = 100000, balance = 0),
                        balance(JIHUN, ExpenseCurrency.KRW, paidAmount = 100000, shareAmount = 100000, balance = 0),
                    )
                singleCurrency.transfers shouldBe emptyList()
            }
        }

        test("통화별 정산의 총액과 송금 관계는 참여자 순서와 관계없이 KRW, JPY 순으로 담는다") {
            // given
            // 여행 참여자 ID가 가장 작은 민지는 JPY 지출에만 있습니다.
            val expenses =
                listOf(
                    expense(
                        101,
                        ExpenseCurrency.JPY,
                        amount = 1000,
                        krwAmount = 9000,
                        MINJI,
                        share(DOYUN, amount = 1000, krwAmount = 9000),
                    ),
                    krwExpense(102, 5000, JIHUN, krwShare(SEOYEON, 5000)),
                )

            // when
            val result = calculator.calculate(SettlementMethod.BY_CURRENCY, expenses)

            // then
            assertSoftly {
                result.totals shouldBe
                    listOf(
                        SettlementCalculation.Total(ExpenseCurrency.KRW, amount = 5000, krwAmount = 5000, expenseCount = 1),
                        SettlementCalculation.Total(ExpenseCurrency.JPY, amount = 1000, krwAmount = 9000, expenseCount = 1),
                    )
                result.balances shouldBe
                    listOf(
                        balance(MINJI, ExpenseCurrency.JPY, paidAmount = 1000, shareAmount = 0, balance = 1000),
                        balance(JIHUN, ExpenseCurrency.KRW, paidAmount = 5000, shareAmount = 0, balance = 5000),
                        balance(SEOYEON, ExpenseCurrency.KRW, paidAmount = 0, shareAmount = 5000, balance = -5000),
                        balance(DOYUN, ExpenseCurrency.JPY, paidAmount = 0, shareAmount = 1000, balance = -1000),
                    )
                result.transfers shouldBe
                    listOf(
                        transfer(SEOYEON, JIHUN, ExpenseCurrency.KRW, 5000),
                        transfer(DOYUN, MINJI, ExpenseCurrency.JPY, 1000),
                    )
            }
        }

        test("통화별 정산에서 잔액이 모두 0원인 통화는 총액과 잔액 목록에 남고 송금 관계만 없다") {
            // given
            val expenses =
                listOf(
                    expense(
                        101,
                        ExpenseCurrency.JPY,
                        amount = 1000,
                        krwAmount = 9000,
                        MINJI,
                        share(JIHUN, amount = 1000, krwAmount = 9000),
                    ),
                    expense(
                        102,
                        ExpenseCurrency.JPY,
                        amount = 1000,
                        krwAmount = 9000,
                        JIHUN,
                        share(MINJI, amount = 1000, krwAmount = 9000),
                    ),
                    krwExpense(103, 5000, MINJI, krwShare(JIHUN, 5000)),
                )

            // when
            val result = calculator.calculate(SettlementMethod.BY_CURRENCY, expenses)

            // then
            assertSoftly {
                result.totals shouldBe
                    listOf(
                        SettlementCalculation.Total(ExpenseCurrency.KRW, amount = 5000, krwAmount = 5000, expenseCount = 1),
                        SettlementCalculation.Total(ExpenseCurrency.JPY, amount = 2000, krwAmount = 18000, expenseCount = 2),
                    )
                result.balances shouldBe
                    listOf(
                        balance(MINJI, ExpenseCurrency.KRW, paidAmount = 5000, shareAmount = 0, balance = 5000),
                        balance(MINJI, ExpenseCurrency.JPY, paidAmount = 1000, shareAmount = 1000, balance = 0),
                        balance(JIHUN, ExpenseCurrency.KRW, paidAmount = 0, shareAmount = 5000, balance = -5000),
                        balance(JIHUN, ExpenseCurrency.JPY, paidAmount = 1000, shareAmount = 1000, balance = 0),
                    )
                result.transfers shouldBe listOf(transfer(JIHUN, MINJI, ExpenseCurrency.KRW, 5000))
            }
        }

        test("지출이 USD뿐인 통화별 정산은 총액, 잔액과 송금 관계가 모두 USD이고 결제 통화별 부담액은 담지 않는다") {
            // given
            val expenses =
                listOf(
                    expense(
                        101,
                        ExpenseCurrency.USD,
                        amount = 1001,
                        krwAmount = 14000,
                        MINJI,
                        share(MINJI, amount = 501, krwAmount = 7000),
                        share(JIHUN, amount = 500, krwAmount = 7000),
                    ),
                )

            // when
            val result = calculator.calculate(SettlementMethod.BY_CURRENCY, expenses)

            // then
            result shouldBe
                SettlementCalculation(
                    totals = listOf(SettlementCalculation.Total(ExpenseCurrency.USD, amount = 1001, krwAmount = 14000, expenseCount = 1)),
                    balances =
                        listOf(
                            balance(MINJI, ExpenseCurrency.USD, paidAmount = 1001, shareAmount = 501, balance = 500),
                            balance(JIHUN, ExpenseCurrency.USD, paidAmount = 0, shareAmount = 500, balance = -500),
                        ),
                    shares = emptyList(),
                    transfers = listOf(transfer(JIHUN, MINJI, ExpenseCurrency.USD, 500)),
                )
        }

        test("화면정의서 SETTLE-03 예시: 통화별이면 통화마다, 원화 통합이면 KRW 하나에 총액, 원화 환산액과 지출 건수를 담는다") {
            // given
            // 환율은 1달러에 1,334원, 1엔에 9.08원이고 USD 금액은 센트입니다.
            val expenses =
                listOf(
                    halvedExpense(101, ExpenseCurrency.USD, amount = 100000, krwAmount = 1334000, MINJI),
                    halvedExpense(102, ExpenseCurrency.USD, amount = 80000, krwAmount = 1067200, JIHUN),
                    halvedExpense(103, ExpenseCurrency.USD, amount = 70000, krwAmount = 933800, MINJI),
                    halvedExpense(104, ExpenseCurrency.JPY, amount = 20000, krwAmount = 181600, MINJI),
                    halvedExpense(105, ExpenseCurrency.JPY, amount = 10000, krwAmount = 90800, SEOYEON),
                    halvedExpense(106, ExpenseCurrency.JPY, amount = 10000, krwAmount = 90800, JIHUN),
                    halvedExpense(107, ExpenseCurrency.JPY, amount = 6000, krwAmount = 54480, SEOYEON),
                    halvedExpense(108, ExpenseCurrency.JPY, amount = 4000, krwAmount = 36320, MINJI),
                    halvedExpense(109, ExpenseCurrency.KRW, amount = 2000000, krwAmount = 2000000, MINJI),
                    halvedExpense(110, ExpenseCurrency.KRW, amount = 1000000, krwAmount = 1000000, SEOYEON),
                )

            // when
            val byCurrency = calculator.calculate(SettlementMethod.BY_CURRENCY, expenses)
            val singleCurrency = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            assertSoftly {
                byCurrency.totals shouldBe
                    listOf(
                        SettlementCalculation.Total(ExpenseCurrency.KRW, amount = 3000000, krwAmount = 3000000, expenseCount = 2),
                        SettlementCalculation.Total(ExpenseCurrency.JPY, amount = 50000, krwAmount = 454000, expenseCount = 5),
                        SettlementCalculation.Total(ExpenseCurrency.USD, amount = 250000, krwAmount = 3335000, expenseCount = 3),
                    )
                singleCurrency.totals shouldBe
                    listOf(SettlementCalculation.Total(ExpenseCurrency.KRW, amount = 6789000, krwAmount = 6789000, expenseCount = 10))
                for (result in listOf(byCurrency, singleCurrency)) {
                    result.totals.associate { it.currency to it.amount } shouldBe
                        result.balances.groupBy({ it.currency }, { it.paidAmount }).mapValues { (_, paidAmounts) -> paidAmounts.sum() }
                }
            }
        }

        test("부담하지 않은 결제자는 부담액 0원으로 잔액 목록에 담고 결제 통화별 부담액에는 담지 않는다") {
            // given
            val expenses = listOf(krwExpense(101, 10000, MINJI, krwShare(JIHUN, 10000)))

            // when
            val result = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            assertSoftly {
                result.balances shouldBe
                    listOf(
                        balance(MINJI, ExpenseCurrency.KRW, paidAmount = 10000, shareAmount = 0, balance = 10000),
                        balance(JIHUN, ExpenseCurrency.KRW, paidAmount = 0, shareAmount = 10000, balance = -10000),
                    )
                result.shares shouldBe listOf(SettlementCalculation.Share(JIHUN, ExpenseCurrency.KRW, amount = 10000, krwAmount = 10000))
            }
        }

        test("원화 통합이면 부담액이 0인 결제 통화는 결제 통화별 부담액에서 빼고, 부담액이 모두 0인 참여자도 잔액 목록에는 남는다") {
            // given
            // 3,000엔에서 지훈, 결제자 도윤과 비로그인 참여자의 부담액은 0엔
            val expenses =
                listOf(
                    krwExpense(101, 30000, MINJI, krwShare(MINJI, 10000), krwShare(JIHUN, 10000), krwShare(SEOYEON, 10000)),
                    expense(
                        102,
                        ExpenseCurrency.JPY,
                        amount = 3000,
                        krwAmount = 27000,
                        DOYUN,
                        share(MINJI, amount = 1500, krwAmount = 13500),
                        share(JIHUN, amount = 0, krwAmount = 0),
                        share(SEOYEON, amount = 1500, krwAmount = 13500),
                        share(DOYUN, amount = 0, krwAmount = 0),
                        share(GUEST, amount = 0, krwAmount = 0),
                    ),
                )

            // when
            val result = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            result shouldBe
                SettlementCalculation(
                    totals = listOf(SettlementCalculation.Total(ExpenseCurrency.KRW, amount = 57000, krwAmount = 57000, expenseCount = 2)),
                    balances =
                        listOf(
                            balance(MINJI, ExpenseCurrency.KRW, paidAmount = 30000, shareAmount = 23500, balance = 6500),
                            balance(JIHUN, ExpenseCurrency.KRW, paidAmount = 0, shareAmount = 10000, balance = -10000),
                            balance(SEOYEON, ExpenseCurrency.KRW, paidAmount = 0, shareAmount = 23500, balance = -23500),
                            balance(DOYUN, ExpenseCurrency.KRW, paidAmount = 27000, shareAmount = 0, balance = 27000),
                            balance(GUEST, ExpenseCurrency.KRW, paidAmount = 0, shareAmount = 0, balance = 0),
                        ),
                    shares =
                        listOf(
                            SettlementCalculation.Share(MINJI, ExpenseCurrency.KRW, amount = 10000, krwAmount = 10000),
                            SettlementCalculation.Share(MINJI, ExpenseCurrency.JPY, amount = 1500, krwAmount = 13500),
                            SettlementCalculation.Share(JIHUN, ExpenseCurrency.KRW, amount = 10000, krwAmount = 10000),
                            SettlementCalculation.Share(SEOYEON, ExpenseCurrency.KRW, amount = 10000, krwAmount = 10000),
                            SettlementCalculation.Share(SEOYEON, ExpenseCurrency.JPY, amount = 1500, krwAmount = 13500),
                        ),
                    transfers =
                        listOf(
                            transfer(SEOYEON, DOYUN, ExpenseCurrency.KRW, 23500),
                            transfer(JIHUN, DOYUN, ExpenseCurrency.KRW, 3500),
                            transfer(JIHUN, MINJI, ExpenseCurrency.KRW, 6500),
                        ),
                )
        }

        test("원화 통합이면 한 지출의 부담액이 0이어도 같은 결제 통화의 합계가 0보다 크면 결제 통화별 부담액에 담는다") {
            // given
            // 지훈과 서연은 한 지출에서만, 도윤은 두 지출에서 모두 부담액이 0엔
            val expenses =
                listOf(
                    expense(
                        101,
                        ExpenseCurrency.JPY,
                        amount = 3000,
                        krwAmount = 27000,
                        MINJI,
                        share(MINJI, amount = 2000, krwAmount = 18000),
                        share(JIHUN, amount = 0, krwAmount = 0),
                        share(SEOYEON, amount = 1000, krwAmount = 9000),
                        share(DOYUN, amount = 0, krwAmount = 0),
                    ),
                    expense(
                        102,
                        ExpenseCurrency.JPY,
                        amount = 3000,
                        krwAmount = 27000,
                        MINJI,
                        share(MINJI, amount = 2000, krwAmount = 18000),
                        share(JIHUN, amount = 1000, krwAmount = 9000),
                        share(SEOYEON, amount = 0, krwAmount = 0),
                        share(DOYUN, amount = 0, krwAmount = 0),
                    ),
                )

            // when
            val result = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            result.shares shouldBe
                listOf(
                    SettlementCalculation.Share(MINJI, ExpenseCurrency.JPY, amount = 4000, krwAmount = 36000),
                    SettlementCalculation.Share(JIHUN, ExpenseCurrency.JPY, amount = 1000, krwAmount = 9000),
                    SettlementCalculation.Share(SEOYEON, ExpenseCurrency.JPY, amount = 1000, krwAmount = 9000),
                )
        }

        test("원화 통합이면 결제 통화 부담액이 0보다 크면 원화 부담액이 0원이어도 결제 통화별 부담액에 담는다") {
            // given
            // 10엔을 환율 0.40으로 환산한 4원. 1엔을 부담한 지훈의 원화 부담액은 0원
            val expenses =
                listOf(
                    expense(
                        101,
                        ExpenseCurrency.JPY,
                        amount = 10,
                        krwAmount = 4,
                        MINJI,
                        share(MINJI, amount = 9, krwAmount = 4),
                        share(JIHUN, amount = 1, krwAmount = 0),
                    ),
                )

            // when
            val result = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            result.shares shouldBe
                listOf(
                    SettlementCalculation.Share(MINJI, ExpenseCurrency.JPY, amount = 9, krwAmount = 4),
                    SettlementCalculation.Share(JIHUN, ExpenseCurrency.JPY, amount = 1, krwAmount = 0),
                )
        }

        test("통화별이면 부담액이 0인 부담자도 그 통화의 잔액 목록에 남고 결제 통화별 부담액은 비어 있다") {
            // given
            // 3,000엔에서 지훈, 결제자 도윤과 비로그인 참여자의 부담액은 0엔
            val expenses =
                listOf(
                    krwExpense(101, 30000, MINJI, krwShare(MINJI, 10000), krwShare(JIHUN, 10000), krwShare(SEOYEON, 10000)),
                    expense(
                        102,
                        ExpenseCurrency.JPY,
                        amount = 3000,
                        krwAmount = 27000,
                        DOYUN,
                        share(MINJI, amount = 1500, krwAmount = 13500),
                        share(JIHUN, amount = 0, krwAmount = 0),
                        share(SEOYEON, amount = 1500, krwAmount = 13500),
                        share(DOYUN, amount = 0, krwAmount = 0),
                        share(GUEST, amount = 0, krwAmount = 0),
                    ),
                )

            // when
            val result = calculator.calculate(SettlementMethod.BY_CURRENCY, expenses)

            // then
            assertSoftly {
                result.balances.filter { it.currency == ExpenseCurrency.JPY } shouldBe
                    listOf(
                        balance(MINJI, ExpenseCurrency.JPY, paidAmount = 0, shareAmount = 1500, balance = -1500),
                        balance(JIHUN, ExpenseCurrency.JPY, paidAmount = 0, shareAmount = 0, balance = 0),
                        balance(SEOYEON, ExpenseCurrency.JPY, paidAmount = 0, shareAmount = 1500, balance = -1500),
                        balance(DOYUN, ExpenseCurrency.JPY, paidAmount = 3000, shareAmount = 0, balance = 3000),
                        balance(GUEST, ExpenseCurrency.JPY, paidAmount = 0, shareAmount = 0, balance = 0),
                    )
                result.shares shouldBe emptyList()
            }
        }

        test("원화 통합이면 KRW, JPY, USD, EUR, CNY 지출을 모두 원화로 합산하고, 결제 통화별 부담액은 입력 순서와 관계없이 KRW, JPY, USD, EUR, CNY 순으로 담는다") {
            // given
            // 지출을 USD, CNY, KRW, EUR, JPY 순으로 넣습니다. 통화 순서의 앞뒤를 그대로 두거나 뒤집어도 기대 순서가 되지 않게 섞었습니다.
            // 원화 합계는 316,000원입니다. 결제액은 민지 114,000원(USD, KRW), 지훈 40,000원(CNY), 서연 162,000원(EUR, JPY)입니다.
            val expenses =
                listOf(
                    expense(
                        101,
                        ExpenseCurrency.USD,
                        amount = 6000,
                        krwAmount = 84000,
                        MINJI,
                        share(MINJI, amount = 2000, krwAmount = 28000),
                        share(JIHUN, amount = 2000, krwAmount = 28000),
                        share(SEOYEON, amount = 2000, krwAmount = 28000),
                    ),
                    expense(
                        102,
                        ExpenseCurrency.CNY,
                        amount = 20000,
                        krwAmount = 40000,
                        JIHUN,
                        share(MINJI, amount = 8000, krwAmount = 16000),
                        share(JIHUN, amount = 7000, krwAmount = 14000),
                        share(SEOYEON, amount = 5000, krwAmount = 10000),
                    ),
                    krwExpense(103, 30000, MINJI, krwShare(MINJI, 10000), krwShare(JIHUN, 10000), krwShare(SEOYEON, 10000)),
                    expense(
                        104,
                        ExpenseCurrency.EUR,
                        amount = 9000,
                        krwAmount = 135000,
                        SEOYEON,
                        share(MINJI, amount = 3000, krwAmount = 45000),
                        share(JIHUN, amount = 3000, krwAmount = 45000),
                        share(SEOYEON, amount = 3000, krwAmount = 45000),
                    ),
                    expense(
                        105,
                        ExpenseCurrency.JPY,
                        amount = 3000,
                        krwAmount = 27000,
                        SEOYEON,
                        share(MINJI, amount = 1000, krwAmount = 9000),
                        share(JIHUN, amount = 1000, krwAmount = 9000),
                        share(SEOYEON, amount = 1000, krwAmount = 9000),
                    ),
                )

            // when
            val result = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            assertSoftly {
                result.totals shouldBe
                    listOf(SettlementCalculation.Total(ExpenseCurrency.KRW, amount = 316000, krwAmount = 316000, expenseCount = 5))
                result.balances shouldBe
                    listOf(
                        balance(MINJI, ExpenseCurrency.KRW, paidAmount = 114000, shareAmount = 108000, balance = 6000),
                        balance(JIHUN, ExpenseCurrency.KRW, paidAmount = 40000, shareAmount = 106000, balance = -66000),
                        balance(SEOYEON, ExpenseCurrency.KRW, paidAmount = 162000, shareAmount = 102000, balance = 60000),
                    )
                result.shares shouldBe
                    listOf(
                        SettlementCalculation.Share(MINJI, ExpenseCurrency.KRW, amount = 10000, krwAmount = 10000),
                        SettlementCalculation.Share(MINJI, ExpenseCurrency.JPY, amount = 1000, krwAmount = 9000),
                        SettlementCalculation.Share(MINJI, ExpenseCurrency.USD, amount = 2000, krwAmount = 28000),
                        SettlementCalculation.Share(MINJI, ExpenseCurrency.EUR, amount = 3000, krwAmount = 45000),
                        SettlementCalculation.Share(MINJI, ExpenseCurrency.CNY, amount = 8000, krwAmount = 16000),
                        SettlementCalculation.Share(JIHUN, ExpenseCurrency.KRW, amount = 10000, krwAmount = 10000),
                        SettlementCalculation.Share(JIHUN, ExpenseCurrency.JPY, amount = 1000, krwAmount = 9000),
                        SettlementCalculation.Share(JIHUN, ExpenseCurrency.USD, amount = 2000, krwAmount = 28000),
                        SettlementCalculation.Share(JIHUN, ExpenseCurrency.EUR, amount = 3000, krwAmount = 45000),
                        SettlementCalculation.Share(JIHUN, ExpenseCurrency.CNY, amount = 7000, krwAmount = 14000),
                        SettlementCalculation.Share(SEOYEON, ExpenseCurrency.KRW, amount = 10000, krwAmount = 10000),
                        SettlementCalculation.Share(SEOYEON, ExpenseCurrency.JPY, amount = 1000, krwAmount = 9000),
                        SettlementCalculation.Share(SEOYEON, ExpenseCurrency.USD, amount = 2000, krwAmount = 28000),
                        SettlementCalculation.Share(SEOYEON, ExpenseCurrency.EUR, amount = 3000, krwAmount = 45000),
                        SettlementCalculation.Share(SEOYEON, ExpenseCurrency.CNY, amount = 5000, krwAmount = 10000),
                    )
                result.transfers shouldBe
                    listOf(
                        transfer(JIHUN, SEOYEON, ExpenseCurrency.KRW, 60000),
                        transfer(JIHUN, MINJI, ExpenseCurrency.KRW, 6000),
                    )
                // 원화 부담액 합계는 총액과, 송금 합계는 보낼 돈의 합계와 같습니다.
                result.shares.sumOf { it.krwAmount } shouldBe 316000
                result.transfers.sumOf { it.amount } shouldBe 66000
            }
        }

        test("혼자 결제하고 혼자 부담한 지출만 있으면 그 참여자의 잔액은 0원이고 송금 관계는 없다") {
            // given
            val expenses = listOf(krwExpense(101, 10000, MINJI, krwShare(MINJI, 10000)))

            // when
            val result = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            assertSoftly {
                result.balances shouldBe
                    listOf(balance(MINJI, ExpenseCurrency.KRW, paidAmount = 10000, shareAmount = 10000, balance = 0))
                result.transfers shouldBe emptyList()
            }
        }

        test("최종 결제액이 0원인 지출도 결제자와 부담자를 0원으로 담고 송금 관계는 만들지 않는다") {
            // given
            val expenses =
                listOf(expense(101, ExpenseCurrency.JPY, amount = 0, krwAmount = 0, MINJI, share(JIHUN, amount = 0, krwAmount = 0)))

            // when
            val result = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            result shouldBe
                SettlementCalculation(
                    totals = listOf(SettlementCalculation.Total(ExpenseCurrency.KRW, amount = 0, krwAmount = 0, expenseCount = 1)),
                    balances =
                        listOf(
                            balance(MINJI, ExpenseCurrency.KRW, paidAmount = 0, shareAmount = 0, balance = 0),
                            balance(JIHUN, ExpenseCurrency.KRW, paidAmount = 0, shareAmount = 0, balance = 0),
                        ),
                    shares = emptyList(),
                    transfers = emptyList(),
                )
        }

        test("결제한 적 없는 비로그인 참여자는 결제액이 0원이고 송금인만 된다") {
            // given
            val expenses =
                listOf(
                    krwExpense(101, 30000, MINJI, krwShare(MINJI, 10000), krwShare(JIHUN, 10000), krwShare(GUEST, 10000)),
                    krwExpense(102, 12000, JIHUN, krwShare(MINJI, 4000), krwShare(JIHUN, 4000), krwShare(GUEST, 4000)),
                )

            // when
            val result = calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            assertSoftly {
                result.balances shouldBe
                    listOf(
                        balance(MINJI, ExpenseCurrency.KRW, paidAmount = 30000, shareAmount = 14000, balance = 16000),
                        balance(JIHUN, ExpenseCurrency.KRW, paidAmount = 12000, shareAmount = 14000, balance = -2000),
                        balance(GUEST, ExpenseCurrency.KRW, paidAmount = 0, shareAmount = 14000, balance = -14000),
                    )
                result.transfers shouldBe
                    listOf(
                        transfer(GUEST, MINJI, ExpenseCurrency.KRW, 14000),
                        transfer(JIHUN, MINJI, ExpenseCurrency.KRW, 2000),
                    )
            }
        }

        test("지출과 부담액의 입력 순서를 섞어도 결과가 같다") {
            // given
            // 원화 지출만 보면 민지와 지훈, 서연과 도윤의 잔액이 같아 입력 순서대로 계산하면 짝이 달라지는 입력입니다.
            val expenses =
                listOf(
                    krwExpense(101, 10000, MINJI, krwShare(MINJI, 5000), krwShare(SEOYEON, 5000)),
                    krwExpense(102, 10000, JIHUN, krwShare(JIHUN, 5000), krwShare(DOYUN, 5000)),
                    expense(
                        103,
                        ExpenseCurrency.JPY,
                        amount = 2000,
                        krwAmount = 18000,
                        DOYUN,
                        share(SEOYEON, amount = 1000, krwAmount = 9000),
                        share(DOYUN, amount = 1000, krwAmount = 9000),
                    ),
                )
            val shuffledExpenses = expenses.reversed().map { it.copy(shares = it.shares.reversed()) }

            // when
            val results = SettlementMethod.entries.associateWith { calculator.calculate(it, expenses) }
            val shuffledResults = SettlementMethod.entries.associateWith { calculator.calculate(it, shuffledExpenses) }

            // then
            assertSoftly {
                shuffledResults shouldBe results
                shuffledResults.getValue(SettlementMethod.BY_CURRENCY).transfers shouldBe
                    listOf(
                        transfer(SEOYEON, MINJI, ExpenseCurrency.KRW, 5000),
                        transfer(DOYUN, JIHUN, ExpenseCurrency.KRW, 5000),
                        transfer(SEOYEON, DOYUN, ExpenseCurrency.JPY, 1000),
                    )
            }
        }

        test("정산할 지출이 없으면 실패한다") {
            // when
            val failures =
                SettlementMethod.entries.map { shouldThrow<IllegalArgumentException> { calculator.calculate(it, emptyList()) } }

            // then
            failures.map { it.message }.distinct() shouldBe listOf("정산할 지출이 없습니다.")
        }

        test("부담자가 없는 0원 지출이 있으면 정산 방식과 관계없이 실패한다") {
            // given
            val expenses =
                listOf(
                    krwExpense(101, 10000, MINJI, krwShare(JIHUN, 10000)),
                    expense(102, ExpenseCurrency.JPY, amount = 0, krwAmount = 0, MINJI),
                )

            // when
            val failures =
                SettlementMethod.entries.map { shouldThrow<IllegalArgumentException> { calculator.calculate(it, expenses) } }

            // then
            failures.map { it.message }.distinct() shouldBe listOf("지출의 부담자가 없습니다. expenseId=102")
        }

        test("부담액이나 원화 부담액의 합계가 결제액과 다른 지출이 있으면 정산 방식과 관계없이 실패한다") {
            // given
            // 원화 부담액 합계 9,201원이 원화 결제액 9,200원보다 1원 큽니다.
            val krwMismatched =
                listOf(
                    expense(
                        101,
                        ExpenseCurrency.JPY,
                        amount = 1000,
                        krwAmount = 9200,
                        MINJI,
                        share(MINJI, amount = 500, krwAmount = 4600),
                        share(JIHUN, amount = 500, krwAmount = 4601),
                    ),
                )
            // 부담액 합계 999엔이 결제액 1,000엔보다 1엔 작습니다.
            val amountMismatched =
                listOf(
                    expense(
                        102,
                        ExpenseCurrency.JPY,
                        amount = 1000,
                        krwAmount = 9200,
                        MINJI,
                        share(MINJI, amount = 500, krwAmount = 4600),
                        share(JIHUN, amount = 499, krwAmount = 4600),
                    ),
                )

            // when
            val krwFailures =
                SettlementMethod.entries.map { shouldThrow<IllegalArgumentException> { calculator.calculate(it, krwMismatched) } }
            val amountFailures =
                SettlementMethod.entries.map { shouldThrow<IllegalArgumentException> { calculator.calculate(it, amountMismatched) } }

            // then
            assertSoftly {
                krwFailures.map { it.message }.distinct() shouldBe listOf("지출의 부담액 합계가 결제액과 다릅니다. expenseId=101")
                amountFailures.map { it.message }.distinct() shouldBe listOf("지출의 부담액 합계가 결제액과 다릅니다. expenseId=102")
            }
        }

        test("두 지출의 차이를 더하면 0원이어도 부담액 합계가 결제액과 다른 지출이 있으면 실패한다") {
            // given
            // 차이가 각각 +1원과 -1원이라 잔액 합계는 0원입니다.
            val expenses =
                listOf(
                    krwExpense(103, 10000, MINJI, krwShare(MINJI, 5000), krwShare(JIHUN, 5001)),
                    krwExpense(104, 10000, MINJI, krwShare(MINJI, 5000), krwShare(JIHUN, 4999)),
                )

            // when
            val failure = shouldThrow<IllegalArgumentException> { calculator.calculate(SettlementMethod.SINGLE_CURRENCY, expenses) }

            // then
            failure.message shouldBe "지출의 부담액 합계가 결제액과 다릅니다. expenseId=103"
        }

        test("스냅샷 계산은 탈퇴 회원의 부담액을 지워 합계가 결제액과 다른 지출도 남은 기록으로 총액과 잔액을 만들고 송금 관계는 계산하지 않는다") {
            // given
            val expenses = listOf(krwExpense(101, 90000, MINJI, krwShare(MINJI, 30000), krwShare(JIHUN, 30000)))

            // when
            val result = calculator.calculateSnapshot(SettlementMethod.SINGLE_CURRENCY, expenses)

            // then
            assertSoftly {
                result.totals shouldBe
                    listOf(SettlementCalculation.Total(ExpenseCurrency.KRW, amount = 90000, krwAmount = 90000, expenseCount = 1))
                result.balances shouldBe
                    listOf(
                        balance(MINJI, ExpenseCurrency.KRW, paidAmount = 90000, shareAmount = 30000, balance = 60000),
                        balance(JIHUN, ExpenseCurrency.KRW, paidAmount = 0, shareAmount = 30000, balance = -30000),
                    )
                result.transfers shouldBe emptyList()
            }
        }

        test("스냅샷 계산은 포함 지출이 모두 지워진 정산이면 빈 결과를 반환한다") {
            // when
            val result = calculator.calculateSnapshot(SettlementMethod.BY_CURRENCY, emptyList())

            // then
            assertSoftly {
                result.totals shouldBe emptyList()
                result.balances shouldBe emptyList()
                result.transfers shouldBe emptyList()
            }
        }
    }) {
    private companion object {
        const val MINJI = 1L
        const val JIHUN = 2L
        const val SEOYEON = 3L
        const val DOYUN = 4L
        const val JISEON = 5L
        const val GUEST = 6L

        fun expense(
            expenseId: Long,
            currency: ExpenseCurrency,
            amount: Long,
            krwAmount: Long,
            payerTripMemberId: Long,
            vararg shares: SettlementTargetExpense.Share,
        ): SettlementTargetExpense =
            SettlementTargetExpense(
                expenseId = expenseId,
                currency = currency,
                amount = amount,
                krwAmount = krwAmount,
                payerTripMemberId = payerTripMemberId,
                shares = shares.toList(),
            )

        fun share(
            tripMemberId: Long,
            amount: Long,
            krwAmount: Long,
        ): SettlementTargetExpense.Share =
            SettlementTargetExpense.Share(tripMemberId = tripMemberId, amount = amount, krwAmount = krwAmount)

        /** 원화 지출입니다. 결제 통화 금액과 원화 금액이 같습니다. */
        fun krwExpense(
            expenseId: Long,
            amount: Long,
            payerTripMemberId: Long,
            vararg shares: SettlementTargetExpense.Share,
        ): SettlementTargetExpense = expense(expenseId, ExpenseCurrency.KRW, amount, amount, payerTripMemberId, *shares)

        fun krwShare(
            tripMemberId: Long,
            amount: Long,
        ): SettlementTargetExpense.Share = share(tripMemberId, amount, amount)

        /** 민지와 지훈이 절반씩 부담하는 지출입니다. */
        fun halvedExpense(
            expenseId: Long,
            currency: ExpenseCurrency,
            amount: Long,
            krwAmount: Long,
            payerTripMemberId: Long,
        ): SettlementTargetExpense =
            expense(
                expenseId,
                currency,
                amount,
                krwAmount,
                payerTripMemberId,
                share(MINJI, amount = amount / 2, krwAmount = krwAmount / 2),
                share(JIHUN, amount = amount / 2, krwAmount = krwAmount / 2),
            )

        fun balance(
            tripMemberId: Long,
            currency: ExpenseCurrency,
            paidAmount: Long,
            shareAmount: Long,
            balance: Long,
        ): SettlementCalculation.Balance =
            SettlementCalculation.Balance(
                tripMemberId = tripMemberId,
                currency = currency,
                paidAmount = paidAmount,
                shareAmount = shareAmount,
                balance = balance,
            )

        fun transfer(
            senderTripMemberId: Long,
            receiverTripMemberId: Long,
            currency: ExpenseCurrency,
            amount: Long,
        ): SettlementCalculation.Transfer =
            SettlementCalculation.Transfer(
                senderTripMemberId = senderTripMemberId,
                receiverTripMemberId = receiverTripMemberId,
                currency = currency,
                amount = amount,
            )
    }
}
