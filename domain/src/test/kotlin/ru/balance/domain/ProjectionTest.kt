package ru.balance.domain

import java.time.LocalDate
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ProjectionTest {
    private val today = LocalDate.of(2026, 4, 1)
    private val loan = Debt("Кредит", 100_000, 100_000, 1200, 10_000, "2026-05-01")
    private val card = loan.copy(
        type = "Кредитная карта", limit = 120_000, graceAmount = 100_000,
        grace = "2026-05-10", graceSince = "2026-03-31"
    )
    private val account = Account("Кошелёк", 200_000)
    private val book = Book(accounts = listOf(account), debts = listOf(card))

    @Test fun exactMidMonthPaymentSplitsInterestAndPrincipal() {
        val family = Book(debts = listOf(loan))
        val early = family.compareEarly(loan, 20_500, "2026-04-16", false, today)!!
        assertEquals(Installment("2026-04-16", 20_000, 500, 80_000, 20_500), early.after[0])
        assertEquals(400L, early.after[1].interest)
        assertEquals(10_000L, early.nextPayment)
        assertTrue(early.savings > 0)
        assertTrue(early.monthsSaved > 0)
        assertEquals(loan.opening, early.after.sumOf { it.principal })
        val lower = family.compareEarly(loan, 20_500, "2026-04-16", true, today)!!
        assertTrue(lower.nextPayment < loan.payment)
        assertEquals(lower.before.last().date, lower.after.last().date)
        assertEquals(0, lower.monthsSaved)
        assertNull(family.compareEarly(loan, 500, "2026-04-16", true, today))
        assertNull(family.compareEarly(loan, 1000, "2026-03-31", false, today))
        assertNull(family.compareEarly(loan, 1000, early.before.last().date, false, today))
    }

    @Test fun sameDayPaymentCappedAfterRegularPayment() {
        val early = Book(debts = listOf(loan)).compareEarly(loan, 100_000, loan.due, true, today)!!
        assertEquals(91_000L, early.applied)
        assertEquals(101_000L, early.after.single().payment)
        assertEquals(0L, early.nextPayment)
    }

    @Test fun monthlyPlanStartsEachDebtAtItsOwnDueDate() {
        val first = loan.copy(opening = 4000, rate = 0)
        val later = loan.copy(id = "later", due = "2026-07-12", rate = 0, opening = 12_000)
        val plan = Book(debts = listOf(first, later)).plan(Strategy.AVALANCHE)!!
        assertEquals(listOf("2026-05-01", "2026-07-12"), plan.timeline.map { it.date })
        assertEquals(12_000L, plan.timeline.first().remaining)
        assertEquals(16_000L, plan.timeline.sumOf { it.payment })
        assertEquals(plan.interest, plan.timeline.sumOf { it.interest })
        assertEquals(0L, plan.timeline.last().remaining)
    }

    @Test fun graceTracksPrincipalIgnoresEarlierAndCancelledPayments() {
        val pay = Entry(Kind.PAYMENT, 30_000, account.id, today.toString(), debtId = card.id, interest = 500)
        val history = book.post(pay.copy(date = "2026-03-30", id = "other", interest = 0))
            .post(Entry(Kind.EXPENSE, 40_000, "", today.toString(), debtId = card.id))
        val paid = history.post(pay)
        val status = paid.graceStatus(card, today)!!
        assertEquals(70_500L, status.required)
        assertEquals(60_600L, status.additional)
        assertEquals(39L, status.daysLeft)
        assertFalse(status.expired)
        assertFalse(status.covered)
        assertEquals(100_000L, paid.cancel(pay.id).graceStatus(card, today)!!.required)
        val rows = paid.forecast(card, today)
        assertEquals(100L, rows.first().interest)
        assertEquals(card.grace, rows[1].date)
        assertEquals(paid.remaining(card), rows.sumOf { it.principal })
    }

    @Test fun graceOnDueDateMergesPaymentAndAdditional() {
        val sameDay = card.copy(grace = card.due)
        val row = book.forecast(sameDay, today).single()
        assertEquals(0L, row.interest)
        assertEquals(90_000L, row.extra)
        assertEquals(100_000L, row.payment)
        val deadline = LocalDate.parse(card.grace)
        val late = book.post(Entry(Kind.PAYMENT, 100_000, account.id,
            deadline.plusDays(1).toString(), debtId = card.id))
        val missed = late.graceStatus(card, deadline.plusDays(1))!!
        assertTrue(missed.expired)
        assertFalse(missed.covered)
        val timely = book.post(Entry(Kind.PAYMENT, 100_000, account.id, card.grace, debtId = card.id))
        assertTrue(timely.graceStatus(card, deadline)!!.covered)
    }

    @Test fun previousBookUsesManualGraceAmount() {
        val loaded = Json.decodeFromString<Book>(
            """{"debts":[{"name":"Карта","type":"Кредитная карта","initial":10000,"opening":8000,
                "rate":1000,"payment":1000,"due":"2026-05-01","grace":"2026-04-10","graceAmount":6000}]}"""
        )
        val oldCard = loaded.debts.single()
        assertEquals("", oldCard.graceSince)
        assertEquals(6000L, loaded.graceStatus(oldCard, today)!!.additional)
        assertEquals("2026-04-10", loaded.forecast(oldCard, today).first().date)
    }
}
