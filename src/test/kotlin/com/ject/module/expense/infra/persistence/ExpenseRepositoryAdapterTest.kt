package com.ject.module.expense.infra.persistence

import com.ject.global.persistence.violatedUniqueConstraint
import com.ject.module.expense.domain.CreateExpenseCommand
import com.ject.module.expense.domain.Expense
import com.ject.module.expense.domain.ExpenseAmountResult
import com.ject.module.expense.domain.ExpenseCalculation
import com.ject.module.expense.domain.ExpenseCurrency
import com.ject.module.expense.domain.ExpenseIdempotencyKeyDuplicatedException
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.expense.domain.ExpenseShareAmount
import com.ject.module.expense.domain.ExpenseShareTotalResult
import com.ject.module.expense.domain.PaymentMethod
import com.ject.module.expense.domain.RateSource
import com.ject.module.expense.domain.SplitType
import com.ject.module.settlement.domain.Settlement
import com.ject.module.settlement.domain.SettlementRepository
import com.ject.module.settlement.domain.SettlementStatus
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class ExpenseRepositoryAdapterTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var expenseRepository: ExpenseRepository

    @Autowired
    private lateinit var settlementRepository: SettlementRepository

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM expense_share_amount WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM settlement WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
        }

        test("같은 고유키로 지출을 다시 저장하면 ExpenseIdempotencyKeyDuplicatedException을 던지고 처음 지출만 남는다") {
            // given
            val tripId = createTrip()
            val tripMemberId = addGuest(tripId)
            val idempotencyKey = UUID.randomUUID()
            val firstId = expenseRepository.saveExpense(expense(tripId, tripMemberId, idempotencyKey, name = "식사"))

            // when
            val failure =
                shouldThrow<ExpenseIdempotencyKeyDuplicatedException> {
                    expenseRepository.saveExpense(expense(tripId, tripMemberId, idempotencyKey, name = "택시"))
                }

            // then
            assertSoftly {
                (failure.cause as DataIntegrityViolationException).violatedUniqueConstraint() shouldBe "uq_expense_idempotency_key"
                jdbc.queryForList("SELECT id, name FROM expense WHERE idempotency_key = ?", idempotencyKey) shouldBe
                    listOf(mapOf("id" to firstId, "name" to "식사"))
            }
        }

        test("고유키 중복이 아닌 무결성 오류로 지출 저장이 실패하면 오류를 그대로 던진다") {
            // given
            val tripId = createTrip()
            val tripMemberId = addGuest(tripId)
            val idempotencyKey = UUID.randomUUID()
            // expense.name은 50자까지라 51자 지출명은 길이 제한에 걸립니다.
            val expense = expense(tripId, tripMemberId, idempotencyKey, name = "가".repeat(51))

            // when
            val failure = shouldThrow<DataIntegrityViolationException> { expenseRepository.saveExpense(expense) }

            // then
            assertSoftly {
                failure.violatedUniqueConstraint() shouldBe null
                countExpenses(idempotencyKey) shouldBe 0
            }
        }

        test("수정 잠금이 만료 시각과 같거나 지났으면 지출을 바꾸지 않고, 만료 전이면 지정한 시각을 updated_at으로 기록한다") {
            // given
            val tripId = createTrip()
            val tripMemberId = addGuest(tripId)
            val token = UUID.randomUUID()
            val expiresAt = Instant.parse("2026-11-05T03:05:00Z")
            val nows =
                mapOf(
                    "만료 직전" to expiresAt.minusMillis(1),
                    "만료 시각" to expiresAt,
                    "만료 직후" to expiresAt.plusMillis(1),
                )
            val expenseIds =
                nows.mapValues {
                    expenseRepository.saveExpense(
                        expense(tripId, tripMemberId, UUID.randomUUID(), name = "식사", lockToken = token, lockExpiresAt = expiresAt),
                    )
                }
            val before = expenseIds.mapValues { findExpenseRow(it.value) }

            // when
            val updated =
                nows.mapValues { (case, now) ->
                    transactionTemplate.execute {
                        expenseRepository.updateExpenseIfEditLocked(
                            expenseId = expenseIds.getValue(case),
                            tripId = tripId,
                            ownerTripMemberId = tripMemberId,
                            token = token,
                            command = renameCommand(payerTripMemberId = tripMemberId),
                            calculation = ExpenseCalculation(9000, 0, 9000, 9000, emptyList(), emptyList()),
                            now = now,
                        )
                    }
                }

            // then
            val updatedRow = findExpenseRow(expenseIds.getValue("만료 직전"))
            assertSoftly {
                updated shouldBe mapOf("만료 직전" to true, "만료 시각" to false, "만료 직후" to false)
                updatedRow["name"] shouldBe "저녁 식사"
                updatedRow["amount"] shouldBe 9000L
                (updatedRow["updated_at"] as Timestamp).toInstant() shouldBe expiresAt.minusMillis(1)
                findExpenseRow(expenseIds.getValue("만료 시각")) shouldBe before.getValue("만료 시각")
                findExpenseRow(expenseIds.getValue("만료 직후")) shouldBe before.getValue("만료 직후")
            }
        }

        test("수정 잠금이 만료 전이면 지출을 삭제하지 않고, 만료 시각과 같거나 지났으면 지정한 시각을 deleted_at과 updated_at으로 기록한다") {
            // given
            val tripId = createTrip()
            val tripMemberId = addGuest(tripId)
            val expiresAt = Instant.parse("2026-11-05T03:05:00Z")
            val nows =
                mapOf(
                    "만료 직전" to expiresAt.minusMillis(1),
                    "만료 시각" to expiresAt,
                    "만료 직후" to expiresAt.plusMillis(1),
                )
            val expenseIds =
                nows.mapValues {
                    expenseRepository.saveExpense(
                        expense(
                            tripId,
                            tripMemberId,
                            UUID.randomUUID(),
                            name = "식사",
                            lockToken = UUID.randomUUID(),
                            lockExpiresAt = expiresAt,
                        ),
                    )
                }
            val before = expenseIds.mapValues { findExpenseRow(it.value) }

            // when
            val deleted =
                nows.mapValues { (case, now) ->
                    transactionTemplate.execute {
                        expenseRepository.deleteExpenseIfUnlocked(expenseId = expenseIds.getValue(case), tripId = tripId, now = now)
                    }
                }

            // then
            val after = expenseIds.mapValues { findExpenseRow(it.value) }
            assertSoftly {
                deleted shouldBe mapOf("만료 직전" to false, "만료 시각" to true, "만료 직후" to true)
                after.getValue("만료 직전") shouldBe before.getValue("만료 직전")
                after.filterKeys { it != "만료 직전" }.mapValues { (it.value["deleted_at"] as Timestamp?)?.toInstant() } shouldBe
                    mapOf("만료 시각" to expiresAt, "만료 직후" to expiresAt.plusMillis(1))
                after.filterKeys { it != "만료 직전" }.mapValues { (it.value["updated_at"] as Timestamp).toInstant() } shouldBe
                    mapOf("만료 시각" to expiresAt, "만료 직후" to expiresAt.plusMillis(1))
            }
        }

        test("참여자별 원화 부담액 합계는 삭제한 지출을 빼고 더하며, 요청하지 않은 참여자와 부담액이 없는 참여자는 결과에 넣지 않는다") {
            // given
            val tripId = createTrip()
            val minji = addGuest(tripId, "민지")
            val jihun = addGuest(tripId, "지훈")
            val notRequested = addGuest(tripId, "서연")
            val withoutShare = addGuest(tripId, "하준")
            val onlyInDeleted = addGuest(tripId, "도윤")
            val meal = expenseRepository.saveExpense(expense(tripId, minji, UUID.randomUUID(), name = "식사"))
            val taxi =
                expenseRepository.saveExpense(
                    expense(
                        tripId,
                        minji,
                        UUID.randomUUID(),
                        name = "택시",
                        currency = ExpenseCurrency.USD,
                        amount = 1000,
                        exchangeRate = BigDecimal("1380.55"),
                        krwAmount = 13806,
                    ),
                )
            val deleted = expenseRepository.saveExpense(expense(tripId, minji, UUID.randomUUID(), name = "숙소"))
            // 식사와 숙소는 12,000원, 택시는 10.00달러(13,806원)를 나눕니다. 민지는 식사 4,000원, 택시 3.34달러(4,611원)와 삭제할 숙소 6,000원을 부담합니다.
            expenseRepository.saveShareAmounts(
                listOf(
                    shareAmount(tripId, meal, minji, krwAmount = 4000),
                    shareAmount(tripId, meal, jihun, krwAmount = 8000),
                    shareAmount(tripId, taxi, minji, amount = 334, krwAmount = 4611),
                    shareAmount(tripId, taxi, notRequested, amount = 666, krwAmount = 9195),
                    shareAmount(tripId, deleted, minji, krwAmount = 6000),
                    shareAmount(tripId, deleted, onlyInDeleted, krwAmount = 6000),
                ),
            )
            transactionTemplate.execute {
                expenseRepository.deleteExpenseIfUnlocked(expenseId = deleted, tripId = tripId, now = Instant.parse("2026-11-06T00:00:00Z"))
            }

            // when
            val totals = expenseRepository.findShareTotals(listOf(minji, jihun, withoutShare, onlyInDeleted))

            // then
            assertSoftly {
                // 지출을 삭제해도 부담액 행은 남아 있습니다.
                countShareAmounts(deleted) shouldBe 2
                totals shouldContainExactlyInAnyOrder
                    listOf(
                        ExpenseShareTotalResult(tripMemberId = minji, krwAmount = 8611),
                        ExpenseShareTotalResult(tripMemberId = jihun, krwAmount = 8000),
                    )
            }
        }

        test("정산 중이거나 정산을 완료한 지출의 부담액도 참여자별 원화 부담액 합계에 더한다") {
            // given
            val tripId = createTrip()
            val minji = addGuest(tripId, "민지")
            val inProgress = insertSettlement(tripId, status = "IN_PROGRESS")
            val completed = insertSettlement(tripId, status = "COMPLETED")
            val unsettled =
                expenseRepository.saveExpense(
                    expense(tripId, minji, UUID.randomUUID(), name = "식사", amount = 2000, krwAmount = 2000),
                )
            val inProgressExpense =
                expenseRepository.saveExpense(
                    expense(tripId, minji, UUID.randomUUID(), name = "택시", amount = 4000, krwAmount = 4000, settlementId = inProgress),
                )
            val completedExpense =
                expenseRepository.saveExpense(
                    expense(tripId, minji, UUID.randomUUID(), name = "숙소", amount = 6000, krwAmount = 6000, settlementId = completed),
                )
            expenseRepository.saveShareAmounts(
                listOf(
                    shareAmount(tripId, unsettled, minji, krwAmount = 2000),
                    shareAmount(tripId, inProgressExpense, minji, krwAmount = 4000),
                    shareAmount(tripId, completedExpense, minji, krwAmount = 6000),
                ),
            )

            // when
            val totals = expenseRepository.findShareTotals(listOf(minji))

            // then
            totals shouldBe listOf(ExpenseShareTotalResult(tripMemberId = minji, krwAmount = 12000))
        }

        test("정산 점유는 만료 시각과 같거나 지난 수정 잠금을 비우고 점유하며, 만료 전 잠금, 다른 정산, 삭제한 지출과 다른 여행의 지출은 건너뛰고 수정 시각을 바꾸지 않는다") {
            // given
            val tripId = createTrip()
            val tripMemberId = addGuest(tripId)
            val now = Instant.parse("2026-11-05T03:05:00Z")
            val lockExpiries =
                mapOf(
                    "잠금 없음" to null,
                    "만료 시각" to now,
                    "만료 직후" to now.minusMillis(1),
                    "만료 직전" to now.plusMillis(1),
                )
            val expenseIds =
                lockExpiries.mapValues { (_, expiresAt) ->
                    expenseRepository.saveExpense(
                        expense(
                            tripId,
                            tripMemberId,
                            UUID.randomUUID(),
                            name = "식사",
                            lockToken = expiresAt?.let { UUID.randomUUID() },
                            lockExpiresAt = expiresAt,
                        ),
                    )
                }
            val otherTripId = createTrip()
            val skippedIds =
                mapOf(
                    "다른 정산" to expenseRepository.saveExpense(expense(tripId, tripMemberId, UUID.randomUUID(), name = "택시")),
                    "삭제" to expenseRepository.saveExpense(expense(tripId, tripMemberId, UUID.randomUUID(), name = "간식")),
                    "다른 여행" to
                        expenseRepository.saveExpense(expense(otherTripId, addGuest(otherTripId), UUID.randomUUID(), name = "숙소")),
                )
            jdbc.update(
                "UPDATE expense SET settlement_id = ? WHERE id = ?",
                saveDraft(tripId, tripMemberId, now),
                skippedIds.getValue("다른 정산"),
            )
            jdbc.update("UPDATE expense SET deleted_at = ? WHERE id = ?", Timestamp.from(now), skippedIds.getValue("삭제"))
            val before = (expenseIds.values + skippedIds.values).associateWith { findExpenseRow(it) }

            // when
            val (settlementId, occupied) =
                checkNotNull(
                    transactionTemplate.execute {
                        val settlementId = saveDraft(tripId, tripMemberId, now)
                        settlementId to
                            expenseRepository.occupyForSettlement(expenseIds.values + skippedIds.values, tripId, settlementId, now)
                    },
                )

            // then
            val after = expenseIds.mapValues { findExpenseRow(it.value) }
            assertSoftly {
                occupied shouldBe 3
                after.mapValues { it.value["settlement_id"] } shouldBe
                    mapOf("잠금 없음" to settlementId, "만료 시각" to settlementId, "만료 직후" to settlementId, "만료 직전" to null)
                after.mapValues { it.value["edit_lock_token"] != null } shouldBe
                    mapOf("잠금 없음" to false, "만료 시각" to false, "만료 직후" to false, "만료 직전" to true)
                after.mapValues { it.value["updated_at"] } shouldBe expenseIds.mapValues { before.getValue(it.value)["updated_at"] }
                skippedIds.mapValues { findExpenseRow(it.value) } shouldBe skippedIds.mapValues { before.getValue(it.value) }
            }
        }

        test("정산이 점유한 지출의 이름, 결제 날짜, 결제자, 결제액과 부담액을 지출 ID 오름차순, 부담액은 여행 참여자 ID 오름차순으로 조회하고, 다른 정산이 점유했거나 점유되지 않은 지출은 넣지 않는다") {
            // given
            val tripId = createTrip()
            val minji = addGuest(tripId, "민지")
            val jihun = addGuest(tripId, "지훈")
            val now = Instant.parse("2026-11-05T03:00:00Z")
            val settlementId = saveDraft(tripId, minji, now)
            val otherSettlementId = saveDraft(tripId, minji, now)
            // 20.00달러(28,000원): 민지가 결제하고 둘이 10.00달러(14,000원)씩 부담
            val taxi =
                expenseRepository.saveExpense(
                    expense(
                        tripId,
                        minji,
                        UUID.randomUUID(),
                        name = "택시",
                        currency = ExpenseCurrency.USD,
                        amount = 2000,
                        exchangeRate = BigDecimal("1400"),
                        krwAmount = 28000,
                        settlementId = settlementId,
                    ),
                )
            // 원화 9,000원: 지훈이 결제하고 혼자 부담
            val meal =
                expenseRepository.saveExpense(
                    expense(tripId, jihun, UUID.randomUUID(), name = "식사", amount = 9000, krwAmount = 9000, settlementId = settlementId),
                )
            val withoutShare =
                expenseRepository.saveExpense(expense(tripId, minji, UUID.randomUUID(), name = "간식", settlementId = settlementId))
            val inOtherSettlement =
                expenseRepository.saveExpense(expense(tripId, minji, UUID.randomUUID(), name = "숙소", settlementId = otherSettlementId))
            val notOccupied = expenseRepository.saveExpense(expense(tripId, minji, UUID.randomUUID(), name = "입장료"))
            // 부담액은 지출 ID와 여행 참여자 ID의 역순으로 저장합니다.
            expenseRepository.saveShareAmounts(
                listOf(
                    shareAmount(tripId, notOccupied, minji, krwAmount = 12000),
                    shareAmount(tripId, inOtherSettlement, minji, krwAmount = 12000),
                    shareAmount(tripId, meal, jihun, krwAmount = 9000),
                    shareAmount(tripId, taxi, jihun, amount = 1000, krwAmount = 14000),
                    shareAmount(tripId, taxi, minji, amount = 1000, krwAmount = 14000),
                ),
            )

            // 먼저 저장한 지출의 행을 다시 써서 테이블에 저장된 순서가 ID 순서와 다르게 합니다.
            jdbc.update("UPDATE expense SET updated_at = updated_at WHERE id = ?", taxi)

            // when
            val amounts = expenseRepository.findExpenseAmountsBySettlementId(settlementId)

            // then
            amounts shouldBe
                listOf(
                    ExpenseAmountResult(
                        expenseId = taxi,
                        name = "택시",
                        paidDate = LocalDate.parse("2026-11-05"),
                        currency = ExpenseCurrency.USD,
                        amount = 2000,
                        krwAmount = 28000,
                        payerTripMemberId = minji,
                        shares =
                            listOf(
                                ExpenseAmountResult.Share(tripMemberId = minji, amount = 1000, krwAmount = 14000),
                                ExpenseAmountResult.Share(tripMemberId = jihun, amount = 1000, krwAmount = 14000),
                            ),
                    ),
                    ExpenseAmountResult(
                        expenseId = meal,
                        name = "식사",
                        paidDate = LocalDate.parse("2026-11-05"),
                        currency = ExpenseCurrency.KRW,
                        amount = 9000,
                        krwAmount = 9000,
                        payerTripMemberId = jihun,
                        shares = listOf(ExpenseAmountResult.Share(tripMemberId = jihun, amount = 9000, krwAmount = 9000)),
                    ),
                    ExpenseAmountResult(
                        expenseId = withoutShare,
                        name = "간식",
                        paidDate = LocalDate.parse("2026-11-05"),
                        currency = ExpenseCurrency.KRW,
                        amount = 12000,
                        krwAmount = 12000,
                        payerTripMemberId = minji,
                        shares = emptyList(),
                    ),
                )
        }
    }

    /** 테스트가 끝나면 지웁니다. 지출의 외래 키를 채우려고 여행 생성 API 대신 DB에 바로 넣습니다. */
    private fun createTrip(): Long {
        val key = UUID.randomUUID()
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, invite_code, " +
                        "idempotency_key, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 3, 'CONFIRMED', ?, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    key.toString().replace("-", "").take(20),
                    key,
                ),
            )
        tripIds.add(id)
        return id
    }

    private fun addGuest(
        tripId: Long,
        tripNickname: String = "서연",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, trip_nickname, role, status, created_at, updated_at) " +
                    "VALUES (?, ?, 'MEMBER', 'GUEST', now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                tripNickname,
            ),
        )

    /** [amount]를 주지 않으면 원화 지출의 부담액이라 결제 통화 금액과 원화 금액이 같습니다. */
    private fun shareAmount(
        tripId: Long,
        expenseId: Long,
        tripMemberId: Long,
        krwAmount: Long,
        amount: Long = krwAmount,
    ): ExpenseShareAmount =
        ExpenseShareAmount(expenseId = expenseId, tripMemberId = tripMemberId, tripId = tripId, amount = amount, krwAmount = krwAmount)

    private fun countShareAmounts(expenseId: Long): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM expense_share_amount WHERE expense_id = ?", Int::class.java, expenseId))

    /** 정산 업무가 아직 없어 [status] 상태의 정산을 DB에 바로 넣습니다. */
    private fun insertSettlement(
        tripId: Long,
        status: String,
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO settlement (trip_id, settlement_method, status, created_at, updated_at) " +
                    "VALUES (?, 'SINGLE_CURRENCY', ?::settlement_status, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                status,
            ),
        )

    /** [lockToken]을 주면 [tripMemberId]가 [lockExpiresAt]까지 유효한 수정 잠금을 가진 지출입니다. */
    private fun expense(
        tripId: Long,
        tripMemberId: Long,
        idempotencyKey: UUID,
        name: String,
        lockToken: UUID? = null,
        lockExpiresAt: Instant? = null,
        currency: ExpenseCurrency = ExpenseCurrency.KRW,
        amount: Long = 12000,
        exchangeRate: BigDecimal = BigDecimal.ONE,
        krwAmount: Long = 12000,
        settlementId: Long? = null,
    ): Expense =
        Expense(
            tripId = tripId,
            idempotencyKey = idempotencyKey,
            name = name,
            splitType = SplitType.EQUAL,
            originalAmount = amount,
            discountAmount = 0,
            amount = amount,
            currency = currency,
            paidDate = LocalDate.parse("2026-11-05"),
            payerTripMemberId = tripMemberId,
            createdByTripMemberId = tripMemberId,
            paymentMethod = PaymentMethod.CARD,
            exchangeRate = exchangeRate,
            exchangeRateSource = RateSource.MANUAL,
            exchangeRateProvider = null,
            exchangeRateBaseDate = null,
            krwAmount = krwAmount,
            editLockOwnerTripMemberId = if (lockToken == null) null else tripMemberId,
            editLockExpiresAt = lockExpiresAt,
            editLockToken = lockToken,
            settlementId = settlementId,
        )

    /** 지출명과 금액만 바꾸는 수정 입력입니다. */
    private fun renameCommand(payerTripMemberId: Long): CreateExpenseCommand =
        CreateExpenseCommand(
            name = "저녁 식사",
            splitType = SplitType.EQUAL,
            currency = ExpenseCurrency.KRW,
            paidDate = LocalDate.parse("2026-11-05"),
            paymentMethod = PaymentMethod.CARD,
            payerTripMemberId = payerTripMemberId,
            amount = BigDecimal("9000.00"),
            discountAmount = BigDecimal("0.00"),
            exchangeRate = BigDecimal("1.00"),
            exchangeRateSource = RateSource.MANUAL,
            exchangeRateProvider = null,
            exchangeRateBaseDate = null,
            tripMemberIds = listOf(payerTripMemberId),
            items = null,
        )

    private fun saveDraft(
        tripId: Long,
        ownerTripMemberId: Long,
        now: Instant,
    ): Long =
        settlementRepository.saveSettlement(
            Settlement(
                tripId = tripId,
                settlementMethod = null,
                settlementCurrency = null,
                status = SettlementStatus.DRAFT,
                preparationLockOwnerTripMemberId = ownerTripMemberId,
                preparationLockToken = UUID.randomUUID(),
                preparationLockExpiresAt = now.plusSeconds(600),
            ),
        )

    private fun findExpenseRow(expenseId: Long): Map<String, Any?> = jdbc.queryForMap("SELECT * FROM expense WHERE id = ?", expenseId)

    private fun countExpenses(idempotencyKey: UUID): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM expense WHERE idempotency_key = ?", Int::class.java, idempotencyKey))
}
