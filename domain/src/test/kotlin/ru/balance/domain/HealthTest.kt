package ru.balance.domain

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class HealthTest {
    private val today = LocalDate.of(2028, 2, 27)
    private val wallet = Account("Кошелёк", 1001)
    private val book = Book(accounts = listOf(wallet))
    private fun once(kind: Kind, amount: Long, day: Int) = Planned(
        "Событие", kind, amount, wallet.id, "Прочее", today.plusDays(day.toLong()).toString(), Frequency.ONCE
    )

    @Test fun noIncomeDoesNotImplyAvailableCreditOrDisallowExistingSavings() {
        assertNull(Book().health(today).daily)
        val archived = Account("Старый", 4000, archived = true)
        val card = Debt("Карта", 10000, 0, 0, 100, today.toString(), "Кредитная карта", limit = 10000)
        val result = book.copy(accounts = listOf(wallet, archived), debts = listOf(card)).health(today, 100)
        assertNull(result.debtLoadPercent)
        assertNull(result.priority)
        assertEquals(1001L, result.liquid)
        assertEquals(901L, result.available)
        assertEquals(3, result.days)
        assertEquals(300L, result.daily)
        assertThrows(IllegalArgumentException::class.java) { book.health(today, -1) }
    }

    @Test fun futureSalaryCannotPayEarlierExpense() {
        val expense = once(Kind.EXPENSE, 801, 1)
        val salary = once(Kind.INCOME, 5000, 1)
        val sample = book.withPlan(expense).withPlan(salary)
        val result = sample.health(today)
        assertEquals(5200L, result.available)
        assertEquals(100L, result.daily)
        assertEquals(today.plusDays(1), result.limitingDate)
        assertEquals(0L, result.deficit)
        assertEquals(1001L, sample.cash)
        assertTrue(sample.entries.isEmpty())
    }

    @Test fun reserveAndUnpaidExpensesExposeFirstGapAndWorstAmount() {
        val sample = book.withPlan(once(Kind.EXPENSE, 902, -1))
            .withPlan(once(Kind.EXPENSE, 100, 1))
            .withPlan(once(Kind.INCOME, 2000, 2))
        val result = sample.health(today, 100)
        assertEquals(0L, result.daily)
        assertEquals(101L, result.deficit)
        assertEquals(today, result.deficitDate)
        assertEquals(1899L, result.available)
        assertEquals(1002L, result.planned)
    }

    @Test fun monthlyTargetOnlyCapsSpendingAndNeverAddsCash() {
        val capped = book.copy(incomePlan = 600).health(today)
        assertEquals(200L, capped.daily)
        assertNull(capped.limitingDate)
        assertEquals(600L, capped.budgetFree)
        assertEquals(0L, capped.income)
        assertEquals(1001L, capped.available)
        val richPlan = book.copy(incomePlan = 9000).health(today.plusDays(2))
        assertEquals(1001L, richPlan.daily)
        assertEquals(1, richPlan.days)
    }

    @Test fun protectGraceWithoutCountingMinimumTwice() {
        val card = Debt("Карта", 10000, 800, 2990, 100, today.toString(), "Кредитная карта",
            limit = 10000, grace = today.toString(), graceAmount = 800)
        val result = book.copy(debts = listOf(card), incomePlan = 1000).health(today)
        assertEquals(PriorityReason.GRACE, result.priority?.reason)
        assertEquals(800L, result.priority?.amount)
        assertEquals(700L, result.graceExtra)
        assertEquals(100L, result.payments)
        assertEquals(201L, result.available)
        assertEquals(10, result.debtLoadPercent)
        val earlyGrace = book.copy(debts = listOf(card.copy(due = today.plusDays(1).toString()))).health(today)
        assertEquals(800L, earlyGrace.graceExtra)
        assertEquals(0L, earlyGrace.payments)
        assertEquals(result.available, earlyGrace.available)
    }

    @Test fun prioritizeArrearsThenDueDateThenRate() {
        val expensive = Debt("Покупки", 3000, 3000, 2300, 400, today.plusDays(12).toString())
        val soon = expensive.copy(id = "soon", due = today.plusDays(4).toString(), rate = 500)
        val late = expensive.copy(id = "late", due = today.minusDays(1).toString(), rate = 0)
        val sample = book.copy(debts = listOf(expensive, soon, late))
        assertEquals(PriorityReason.OVERDUE, sample.health(today).priority?.reason)
        val partial = sample.post(Entry(Kind.PAYMENT, 150, wallet.id, today.toString(), debtId = late.id))
        assertEquals(250L, partial.health(today).priority?.amount)
        assertEquals(601L, partial.health(today).available)
        val paid = partial.post(Entry(Kind.PAYMENT, 250, wallet.id, today.toString(), debtId = late.id))
        assertEquals(PriorityReason.DUE, paid.health(today).priority?.reason)
        assertEquals(soon, paid.health(today).priority?.debt)
        val ranked = book.copy(debts = listOf(expensive, soon.copy(due = expensive.due)))
        assertEquals(PriorityReason.RATE, ranked.health(today).priority?.reason)
        assertEquals(expensive, ranked.health(today).priority?.debt)
        assertNull(ranked.health(today, reserve = 1100).priority)
    }
}
