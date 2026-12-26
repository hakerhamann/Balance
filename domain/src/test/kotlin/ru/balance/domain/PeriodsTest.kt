package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class PeriodsTest {
    private val date = LocalDate.of(2026, 1, 31)
    private val month = YearMonth.from(date)
    private val account = Account("Кошелёк", 10000)
    private val plan = Planned("Связь", Kind.EXPENSE, 100, account.id, "Дом", date.toString())
    private val base = Book(accounts = listOf(account), plans = listOf(plan),
        incomePlan = 1000, limits = mapOf("Дом" to 250L))

    @Test fun independentMonthsAndReset() {
        val edited = base.withBudget(month, BudgetSettings(600, emptyMap()))
        assertEquals(500L, edited.health(date).daily)
        assertTrue(edited.budget(date).allowances.isEmpty())
        assertEquals(900L, edited.budget(date.plusMonths(1)).free)
        assertEquals(150L, edited.budget(date.plusMonths(1)).allowances.single().free)
        assertEquals(base, edited.withBudget(month, null))
        assertThrows(IllegalArgumentException::class.java) {
            base.withBudget(month, BudgetSettings(-1, emptyMap()))
        }
    }

    @Test fun exceptionAppliesOnceAndSurvivesCancellation() {
        val original = base.calendar(date, date).single()
        val changed = base.changeOccurrence(plan.id, date, 155)
        assertThrows(IllegalArgumentException::class.java) { changed.confirmPlan(original, date) }
        assertEquals(95L, changed.budget(date).allowances.single().free)
        assertEquals(9845L, changed.dailyForecast(date, date).single().balance)
        val event = changed.calendar(date, date).single()
        val paid = changed.confirmPlan(event, date)
        assertEquals(9845L, paid.cash)
        assertEquals(paid, paid.confirmPlan(event, date))
        assertEquals(845L, paid.budget(date).free)
        assertThrows(IllegalArgumentException::class.java) { paid.changeOccurrence(plan.id, date, null) }
        val undone = paid.cancel(paid.entries.single().id)
        assertEquals(undone, undone.confirmPlan(event, date))
        assertEquals(155L, undone.calendar(date, date).single().amount)
        assertEquals(100L, undone.calendar(date.plusDays(1), date.plusMonths(1)).single().amount)
    }

    @Test fun skipAndRestoreAtMonthEnd() {
        val feb = date.plusMonths(1)
        val skipped = base.changeOccurrence(plan.id, feb, null)
        assertEquals(listOf(date, date.plusMonths(2)), skipped.calendar(date, date.plusMonths(2)).map { it.date })
        assertEquals(1000L, skipped.budget(feb).free)
        assertEquals(base, skipped.changeOccurrence(plan.id, feb, plan.amount))
        assertTrue(skipped.removePlan(plan.id).exceptions.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { skipped.withPlan(plan.copy(start = "2026-01-15")) }
        assertThrows(IllegalArgumentException::class.java) { base.changeOccurrence(plan.id, date.plusDays(1), 200) }
    }

    @Test fun historyExcludesUnopenedDebtsAndRejectsEarlierPayments() {
        val debt = Debt("Кредит", 3000, 3000, 0, 100, "2026-02-01")
        val book = base.copy(debts = listOf(debt), debtStarts = mapOf(debt.id to date.toString())).checked()
        assertEquals(0L, book.closingDebt(month.minusMonths(1), month))
        assertEquals(3000L, book.closingDebt(month, month))
        assertThrows(IllegalArgumentException::class.java) {
            book.post(Entry(Kind.PAYMENT, 100, account.id, "2026-01-30", debtId = debt.id))
        }
    }
}
