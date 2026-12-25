package ru.balance.domain

import java.time.LocalDate
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PlanningTest {
    private val date = LocalDate.of(2024, 1, 31)
    private val account = Account("Кошелёк", 5_000)
    private val book = Book(accounts = listOf(account))
    private val expense = Planned("Связь", Kind.EXPENSE, 700, account.id, "Дом", date.toString())
    private val salary = Planned("Доход", Kind.INCOME, 6_000, account.id, "Доход",
        date.toString(), Frequency.WEEKLY)

    @Test fun monthlyDatesStayAnchoredAcrossShortMonthsAndLeapYears() {
        val monthly = book.withPlan(expense)
        val dates = monthly.calendar(date.minusDays(1), date.plusMonths(2)).map { it.date.toString() }
        assertEquals(listOf("2024-01-31", "2024-02-29", "2024-03-31"), dates)
        val annual = book.withPlan(expense.copy(start = "2024-02-29", frequency = Frequency.YEARLY))
        val next = LocalDate.of(2025, 2, 28)
        assertEquals(next, annual.calendar(next, next).single().date)
        val leap = LocalDate.of(2028, 2, 29)
        assertEquals(leap, annual.calendar(leap, leap).single().date)
    }

    @Test fun postingRetryCancellationAndIntentionalReposting() {
        val planned = book.withPlan(expense)
        val event = planned.calendar(date, date).single()
        val posted = planned.confirmPlan(event, date)
        assertEquals(account.opening - expense.amount, posted.cash)
        assertEquals(expense.id, posted.entries.single().plannedId)
        assertEquals(posted, posted.confirmPlan(event, date))
        assertTrue(posted.calendar(date, date).isEmpty())
        assertEquals(posted.cash, posted.dailyForecast(date, date).single().balance)
        val cancelled = posted.cancel(posted.entries.single().id)
        assertEquals(account.opening, cancelled.cash)
        assertEquals(cancelled, cancelled.confirmPlan(event, date))
        assertEquals(cancelled, cancelled.confirmPlan(expense.id, date, date))
        val fresh = cancelled.calendar(date, date).single()
        val again = cancelled.confirmPlan(fresh, date)
        assertEquals(2, again.entries.size)
        assertEquals(1, again.active.size)
        assertEquals(posted.cash, again.cash)
        assertEquals(again.cash, again.removePlan(expense.id).cash)
    }

    @Test fun noPostingAheadOrFromStalePlan() {
        val planned = book.withPlan(expense)
        val event = planned.calendar(date, date).single()
        assertThrows(IllegalArgumentException::class.java) { planned.confirmPlan(event, date.minusDays(1)) }
        val changed = planned.withPlan(expense.copy(category = "Прочее"))
        assertThrows(IllegalArgumentException::class.java) { changed.confirmPlan(event, date) }
        assertThrows(IllegalArgumentException::class.java) { planned.confirmPlan(expense.id, date.minusDays(1), date) }
        val archived = planned.copy(accounts = listOf(account.copy(archived = true)))
        assertTrue(archived.calendar(date, date).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { archived.confirmPlan(event, date) }
    }

    @Test fun forecastIncludesQuietDaysButNeverPostsEntries() {
        val planned = book.withPlan(expense.copy(frequency = Frequency.ONCE)).withPlan(salary)
        val rows = planned.dailyForecast(date, date.plusDays(7))
        assertEquals(8, rows.size)
        assertEquals(10_300L, rows.first().balance)
        assertEquals(10_300L, rows[6].balance)
        assertEquals(16_300L, rows.last().balance)
        assertEquals(2, rows.count { it.events.isNotEmpty() })
        assertEquals(5_000L, planned.cash)
        assertTrue(planned.entries.isEmpty())
        assertEquals(rows.last().balance, planned.confirmPlan(salary.id, date, date)
            .dailyForecast(date, date.plusDays(7)).last().balance)
    }

    @Test fun partialDebtPaymentsOnlyReserveUnpaidPortion() {
        val loan = Debt("Кредит", 2_500, 2_500, 0, 1_000, date.toString())
        val initial = book.copy(debts = listOf(loan))
        val tx = Entry(Kind.PAYMENT, 400, account.id, date.toString(), debtId = loan.id)
        val partial = initial.post(tx)
        val end = date.plusMonths(2)
        assertEquals(listOf(600L, 1_000L, 500L), partial.calendar(date, end).map { it.amount })
        val paid = partial.post(tx.copy(amount = 600, id = "second"))
        assertEquals(listOf(1_000L, 500L), paid.calendar(date, end).map { it.amount })
        assertEquals(2_500L, paid.dailyForecast(date, end).last().balance)
        assertEquals(0L, partial.dailyForecast(date, end).sumOf { it.expenses })
        assertEquals(initial.calendar(date, end), partial.cancel(tx.id).calendar(date, end))
    }

    @Test fun oldDocumentsAndInvalidTemplates() {
        assertTrue(Json.decodeFromString<Book>("{}").plans.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { book.withPlan(expense.copy(start = "2025-02-29")) }
        assertThrows(IllegalArgumentException::class.java) { book.withPlan(expense.copy(amount = 0)) }
        assertThrows(IllegalArgumentException::class.java) { book.withPlan(expense.copy(kind = Kind.PAYMENT)) }
        assertThrows(IllegalArgumentException::class.java) { book.withPlan(expense.copy(accountId = "нет")) }
        assertThrows(IllegalArgumentException::class.java) { book.calendar(date, date.plusDays(366)) }
    }
}
