package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class BillingTest {
    private val due = LocalDate.parse("2026-03-31")
    private val loan = Debt("Кредит", 100000, 100000, 3650, 10000, due.toString())
    private val card = loan.copy(type = "Кредитная карта", limit = 500000, cashRate = 7300)
    private val wallet = Account("Кошелёк", 400000)
    private val book = Book(accounts = listOf(wallet), debts = listOf(card))
    private val tariff = Billing(true, 10000, 50)
    private val rule = Contract(percent = 250, fixed = 10)

    @Test fun freeAmountIsScopedToMonthCardAndDate() {
        val other = card.copy(id = "other")
        val starting = book.copy(debts = listOf(card, other)).withBilling(card, tariff)
        val cash = Entry(Kind.WITHDRAWAL, 8000, wallet.id, "2026-03-10", debtId = card.id)
        val changed = starting.withdraw(cash, 0, true)
            .withdraw(cash.copy(id = "old", date = "2026-02-28"), 0, true)
            .withdraw(cash.copy(id = "other", debtId = other.id), 0, true)
            .withdraw(cash.copy(id = "later", date = "2026-03-20"), 160, false)
        val available = changed.freeCash(card, LocalDate.parse(cash.date))
        assertEquals(2000L, available)
        assertEquals(0L, tariff.fee(rule, 2000, available))
        assertEquals(50L, tariff.fee(rule, 2001, available))
        assertEquals(160L, tariff.fee(rule, 8000, available))
        assertEquals(0L, changed.freeCash(card, due))
        assertEquals(10000L, changed.freeCash(card, due.plusDays(1)))
        assertEquals(2000L, changed.cancel("later").freeCash(card, due))
        assertEquals(0L, changed.cancel("later").active.expenses())
    }

    @Test fun invalidSettingsAndLoanTariffsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { book.withBilling(card, tariff.copy(free = -1)) }
        assertThrows(IllegalArgumentException::class.java) { book.withBilling(card, tariff.copy(minimum = -1)) }
        assertThrows(IllegalArgumentException::class.java) { Book(debts = listOf(loan)).withBilling(loan, tariff) }
    }

    @Test fun monthlyDefaultAndDailyForecastShareCalendarAndPlan() {
        val old = Book(debts = listOf(loan))
        val daily = old.withBilling(loan, Billing(daily = true))
        assertEquals(3042L, old.forecast(loan).first().interest)
        assertEquals(3100L, daily.periodEstimate(loan, true))
        val rows = daily.forecast(loan)
        assertEquals(3100L, rows.first().interest)
        assertEquals(2793L, rows[1].interest)
        assertEquals(rows.sumOf { it.interest }, daily.plan(Strategy.AVALANCHE)!!.interest)
        assertEquals(rows.map { it.payment }, daily.calendar(due, due.plusYears(1)).map { it.amount })
        assertEquals(100000L, rows.sumOf { it.principal })
    }

    @Test fun actualYearAndRateBoundariesRoundOnce() {
        val step = Contract(steps = listOf(RateStep("2026-03-16", 7300)))
        assertEquals(4700L, step.charge(loan, 100000, 0, 0, due.minusMonths(1), due, true))
        val leap = LocalDate.parse("2024-02-29")
        assertEquals(2900L, rule.charge(loan.copy(rate = 3660), 100000, 0, 0, leap.minusDays(29), leap, true))
        assertEquals(200L, rule.charge(loan, 100000, 0, 0, LocalDate.parse("2023-12-30"),
            LocalDate.parse("2024-01-01"), true))
        assertEquals(3L, rule.charge(loan, 100, 0, 0, due.minusMonths(1), due, true))
    }

    @Test fun midMonthPaymentSplitsActualDays() {
        val daily = Book(debts = listOf(loan)).withBilling(loan, Billing(true))
        val day = LocalDate.parse("2026-03-10")
        val choices = daily.earlyOptions(loan, 11000, day.toString(), day)!!
        for (choice in listOf(choices.shorter, choices.lower)) {
            assertEquals(1000L, choice.after[0].interest)
            assertEquals(1890L, choice.after[1].interest)
            assertEquals(100000L, choice.after.sumOf { it.principal })
        }
    }

    @Test fun cashFirstGraceDeadlineIncludesAccruedInterest() {
        val debt = card.copy(grace = "2026-03-10", graceSince = "2026-02-28", graceAmount = 100000)
        val start = due.minusMonths(1)
        val updated = book.copy(debts = listOf(debt)).withBilling(debt, tariff)
            .withContract(debt, Contract(cashFirst = true))
            .post(Entry(Kind.WITHDRAWAL, 10000, wallet.id, start.toString(), debtId = debt.id))
        val row = updated.forecast(debt, start).single()
        assertEquals(200L, row.interest)
        assertEquals(110200L, row.extra)
        assertEquals(row.extra, updated.graceStatus(debt, start)!!.additional)
        assertEquals(0L, updated.cardOptions(debt, start)!!.principalCovered)
    }

    @Test fun seriesMatchesDailySnapshotsIncludingOverpaymentAndCancellation() {
        val month = YearMonth.from(due)
        val payment = Entry(Kind.PAYMENT, 110000, wallet.id, "2026-02-27", debtId = card.id)
        val changed = book.post(payment)
            .withdraw(Entry(Kind.WITHDRAWAL, 12000, wallet.id, "2026-03-02", debtId = card.id), 280, true)
            .post(Entry(Kind.REFUND, 5000, "", "2026-03-03", debtId = card.id))
            .post(Entry(Kind.EXPENSE, 400, wallet.id, "2026-03-04", id = "void")).cancel("void")
        for (sample in listOf(changed, demo(due))) {
            val series = sample.balanceSeries(month, due)
            assertEquals(32, series.size)
            series.forEachIndexed { index, value ->
                val date = month.atDay(1).plusDays(index - 1L).toString()
                assertEquals(sample.copy(entries = sample.active.filter { it.date <= date }).cash, value)
            }
        }
    }
}
