package ru.balance.domain

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class PortfolioTest {
    private val today = LocalDate.of(2026, 3, 5)
    private val account = Account("Кошелёк", 100000)
    private val card = Debt("Карта", 100000, 10000, 1200, 1000, "2026-03-10", "Кредитная карта",
        limit = 100000, grace = "2026-03-15", graceAmount = 4000, graceSince = "2026-03-01", cashRate = 3600)
    private val next = Statement(card.id, "2026-03-02", "2026-03-21", 6000)
    private val book = Book(accounts = listOf(account), debts = listOf(card), statements = listOf(next))
    private fun entry(kind: Kind, amount: Long) = Entry(kind, amount, account.id, today.toString(), debtId = card.id)

    @Test fun overlappingPeriodsCountPrincipalOnlyOnce() {
        val payment = entry(Kind.PAYMENT, 5300).copy(interest = 300)
        val paid = book.post(payment)
        assertEquals(listOf(0L, 5000L), paid.graceLines(card, today).map { it.required })
        assertEquals(next.deadline, paid.graceStatus(card, today)!!.deadline)
        assertEquals(listOf(4000L, 6000L), paid.cancel(payment.id).graceLines(card, today).map { it.required })
        assertEquals(paid, paid.post(payment))
        val rows = book.forecast(card, today)
        assertEquals(listOf(1000L, 3000L, 6000L), rows.map { it.payment })
        assertEquals(9000L, book.health(today).graceExtra)
        assertEquals(3000L, book.graceStatus(card, today)!!.additional)
        assertThrows(IllegalArgumentException::class.java) { book.copy(statements = listOf(next, next)).checked() }
    }

    @Test fun withdrawalIsNotIncomeOrPurchaseAndAccruesOutsideGrace() {
        val draw = entry(Kind.WITHDRAWAL, 2000)
        val updated = book.post(draw)
        assertEquals(102000L, updated.cash)
        assertEquals(12000L, updated.totalDebt)
        assertEquals(book.cash - book.totalDebt, updated.cash - updated.totalDebt)
        assertEquals(0L, updated.budget(today).expenses)
        assertEquals(0L, updated.budget(today).income)
        assertEquals(2000L, updated.cardBalance(card).cash)
        assertEquals(60L, updated.forecast(card, today).first().interest)
        assertEquals(160L, updated.forecast(card, today, false).first().interest)
        assertEquals(160L, updated.plan(Strategy.AVALANCHE)!!.timeline.first().interest)
        val both = updated.earlyOptions(card, 5000, card.due, today)!!
        assertEquals(160L, both.lower.before.first().interest)
        assertEquals(12000L, both.lower.after.sumOf { it.principal })
        assertEquals(12000L, updated.forecast(card, today).sumOf { it.principal })
        assertEquals(updated, updated.post(draw))
        val cancelled = updated.cancel(draw.id)
        assertEquals(book.cash, cancelled.cash)
        assertEquals(book.totalDebt, cancelled.totalDebt)
        assertThrows(IllegalArgumentException::class.java) { book.post(draw.copy(amount = 95000)) }
    }

    @Test fun partialMinimumReservesBothDeadlines() {
        val partial = book.post(entry(Kind.PAYMENT, 400).copy(date = card.due))
        val health = partial.health(LocalDate.parse(card.due))
        assertEquals(600L, health.payments)
        assertEquals(9000L, health.graceExtra)
    }

    @Test fun ownMoneyWithdrawnDoesNotConsumeBudgetTwice() {
        val paid = book.post(entry(Kind.PAYMENT, 11000))
        val draw = paid.post(entry(Kind.WITHDRAWAL, 1500))
        assertEquals(500L, draw.cardBalance(card).cash)
        assertEquals(paid.budget(today).cashExpenses, draw.budget(today).cashExpenses)
        assertEquals(515L, draw.budget(today).outstanding)
        assertEquals(paid.budget(today).free - 515L, draw.budget(today).free)
        assertEquals(0L, draw.cardBalance(card).purchases)
    }

    @Test fun rateLogAndAutomaticArchive() {
        val changed = book.withDebt(card.copy(rate = 1500, cashRate = 4100), "", today)
        assertEquals(1200, changed.rates.single().before)
        assertEquals(4100, changed.rates.single().cashAfter)
        assertEquals(changed, changed.withDebt(changed.debts.single(), "", today))
        val loan = card.copy(type = "Заём", id = "loan", opening = 1000)
        val payment = entry(Kind.PAYMENT, 1000).copy(debtId = loan.id)
        val closed = book.withDebt(loan, "").post(payment)
        assertEquals(listOf(loan), closed.archivedLoans())
        assertTrue(closed.cancel(payment.id).archivedLoans().isEmpty())
        assertTrue(book.post(entry(Kind.PAYMENT, 10000)).archivedLoans().isEmpty())
    }

    @Test fun automaticGoalTracksLedgerAndRejectsDuplicateLinks() {
        val goal = Goal("Отпуск", 120000, 0, "2026-12-01")
        val linked = book.withGoal(goal, account.id)
        val income = Entry(Kind.INCOME, 45000, account.id, today.toString())
        assertEquals(120000L, linked.post(income).goalProgress(goal).saved)
        assertEquals(100000L, linked.post(income).cancel(income.id).goalProgress(goal).saved)
        assertEquals(0L, linked.withGoal(goal, null).goalProgress(goal).saved)
        assertThrows(IllegalArgumentException::class.java) { linked.withGoal(goal.copy(id = "other"), account.id) }
        assertThrows(IllegalArgumentException::class.java) { linked.contribute(goal.id, 100) }
    }
}
