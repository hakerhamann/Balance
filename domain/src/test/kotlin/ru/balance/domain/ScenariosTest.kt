package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class ScenariosTest {
    private val date = LocalDate.of(2026, 1, 31)
    private val next = date.plusDays(2)
    private val account = Account("Кошелёк", 10000)
    private val plan = Planned("Связь", Kind.EXPENSE, 100, account.id, "Дом", date.toString())
    private val book = Book(accounts = listOf(account), plans = listOf(plan), incomePlan = 1000)
    private fun Book.event(on: LocalDate) = calendar(on, on).single()

    @Test fun crossMonthMoveIsSingleAndReplaySafe() {
        val moved = book.changeOccurrence(plan.id, date, 155).moveOccurrence(plan.id, date, next)
        assertEquals(0L, moved.budget(date).reserved)
        assertEquals(255L, moved.budget(next).reserved)
        assertEquals(9845L, moved.dailyForecast(date, next).last().balance)
        assertThrows(IllegalArgumentException::class.java) { moved.confirmPlan(book.event(date), next) }
        val command = moved.event(next)
        val paid = moved.confirmPlan(command, next)
        assertEquals(9845L, paid.cash)
        assertEquals(next.toString(), paid.entries.single().date)
        assertEquals(paid, paid.confirmPlan(command, next))
        assertTrue(paid.calendar(next, next).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { paid.moveOccurrence(plan.id, date, date) }
        val cancelled = paid.cancel(paid.entries.single().id)
        assertEquals(cancelled, cancelled.confirmPlan(command, next))
        assertEquals(155L, cancelled.event(next).amount)
        val restored = cancelled.moveOccurrence(plan.id, date, date)
        assertEquals(9845L, restored.confirmPlan(restored.event(date), next).cash)
    }

    @Test fun moveEarlierAndRejectCollisions() {
        val earlier = date.minusDays(1)
        val moved = book.moveOccurrence(plan.id, date, earlier)
        assertEquals(date, moved.event(earlier).original)
        assertThrows(IllegalArgumentException::class.java) { moved.moveOccurrence(plan.id, date, date.plusMonths(1)) }
        assertThrows(IllegalArgumentException::class.java) { moved.moveOccurrence(plan.id, date.plusMonths(1), earlier) }
        assertTrue(moved.removePlan(plan.id).moves.isEmpty())
        assertTrue(moved.changeOccurrence(plan.id, date, null).calendar(earlier, date).isEmpty())
    }

    @Test fun snapshotCopiesOnlySettings() {
        val from = YearMonth.from(date)
        val to = YearMonth.from(next)
        val settings = BudgetSettings(0, mapOf("Дом" to 250L))
        val copied = book.withBudget(from, settings).copyBudget(from, to).withBudget(from, null)
        assertEquals(settings, copied.settings(to))
        assertEquals(book.plans, copied.plans)
        assertEquals(book.entries, copied.entries)
        assertEquals(copied, copied.copyBudget(to, from).withBudget(from, null))
        assertThrows(IllegalArgumentException::class.java) { copied.copyBudget(from, from) }
    }

    @Test fun cardMinimumDoesNotCountInterestAsPrincipal() {
        val card = Debt("Карта", 10000, 10000, 1200, 1000, next.toString(), "Кредитная карта",
            limit = 10000, graceAmount = 8000, grace = date.plusDays(6).toString())
        val model = book.copy(debts = listOf(card))
        val c = model.cardOptions(card, date)!!
        assertEquals(2000L, c.outsideGrace)
        assertEquals(1000L, c.minimums)
        assertEquals(980L, c.principalCovered)
        assertEquals(7020L, c.extra)
        assertEquals(1003L, c.dailyReserve)
        assertTrue(c.savings!! > 0)
        assertNull(model.cardOptions(card, date.plusDays(7)))
        assertEquals(8000L, model.cardOptions(card.copy(grace = date.toString()), date)!!.dailyReserve)
    }

    @Test fun comparisonUsesSameDateAmountAndPrincipal() {
        val debt = Debt("Кредит", 100000, 100000, 1200, 6000, next.toString())
        val model = book.copy(debts = listOf(debt))
        val options = model.earlyOptions(debt, 30000, next.toString(), date)!!
        assertTrue(options.interestDifference > 0)
        assertTrue(options.lower.nextPayment < options.shorter.nextPayment)
        for (c in listOf(options.shorter, options.lower)) {
            assertEquals(30000L, c.applied)
            assertEquals(100000L, c.after.sumOf { it.principal })
            assertEquals(0L, c.after.last().remaining)
        }
        assertNull(model.earlyOptions(debt, 0, date.toString(), date))
    }
}
