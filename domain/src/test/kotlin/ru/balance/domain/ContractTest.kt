package ru.balance.domain

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ContractTest {
    private val today = LocalDate.parse("2026-03-05")
    private val account = Account("Кошелёк", 100000)
    private val card = Debt("Карта", 100000, 10000, 1200, 1000, "2026-03-10", "Кредитная карта",
        limit = 100000, grace = "2026-03-15", graceAmount = 4000, graceSince = "2026-03-01", cashRate = 3600)
    private val book = Book(accounts = listOf(account), debts = listOf(card))
    private val cash = Entry(Kind.WITHDRAWAL, 2000, account.id, today.toString(), debtId = card.id)
    private val rule = Contract(true, 250, 100)

    @Test fun feeIsAtomicAndIdempotent() {
        assertEquals(101L, rule.fee(20))
        for (onCard in listOf(false, true)) {
            val result = book.withdraw(cash, rule.fee(cash.amount), onCard)
            assertEquals(150L, result.active.expenses())
            assertEquals(0L, result.active.income())
            assertEquals(book.cash - book.totalDebt - 150, result.cash - result.totalDebt)
            assertEquals(if (onCard) 12150L else 12000L, result.remaining(card))
            assertEquals(result, result.withdraw(cash, 150, onCard))
            assertThrows(IllegalArgumentException::class.java) { result.withdraw(cash, 149, onCard) }
            for (entry in result.entries) {
                val cancelled = result.cancel(entry.id)
                assertTrue(cancelled.active.isEmpty())
                assertEquals(book.cash, cancelled.cash)
                assertEquals(book.totalDebt, cancelled.totalDebt)
                assertEquals(cancelled, cancelled.withdraw(cash, 150, onCard))
            }
        }
    }

    @Test fun feeCannotExceedCardLimitOrLoseItsPair() {
        assertThrows(IllegalArgumentException::class.java) { book.withdraw(cash.copy(amount = 90000), 1, true) }
        val posted = book.withdraw(cash, 50, true)
        assertThrows(IllegalArgumentException::class.java) { posted.copy(entries = listOf(cash)).checked() }
    }

    @Test fun priorityControlsPrincipalAndEligiblePayment() {
        val pay = cash.copy(kind = Kind.PAYMENT, id = "pay", amount = 3100, interest = 100)
        val ordinary = book.post(cash).post(pay)
        val first = ordinary.withContract(card, rule)
        assertEquals(2000L, ordinary.cardBalance(card).cash)
        assertEquals(0L, first.cardBalance(card).cash)
        assertEquals(1000L, ordinary.graceStatus(card, today)!!.required)
        assertEquals(3000L, first.graceStatus(card, today)!!.required)
        assertEquals(4000L, first.cancel(pay.id).graceStatus(card, today)!!.required)
    }

    @Test fun graceReserveIncludesPriorityCashOnce() {
        val first = book.withContract(card, rule).post(cash)
        val rows = first.forecast(card, today)
        assertEquals(120L, rows.first().interest)
        assertEquals(5120L, rows[1].extra)
        assertEquals(0L, first.cardOptions(card, today)!!.principalCovered)
        assertEquals(12000L, rows.sumOf { it.principal })
        assertEquals(60L, rows[2].interest)
        assertEquals(first.forecast(card, today, false).sumOf { it.interest },
            first.plan(Strategy.AVALANCHE)!!.interest)
    }

    @Test fun contractAppliesFromDueDateAndSeparatesCashRate() {
        val step = RateStep("2026-04-10", 2400, 4800)
        val changed = book.post(cash).withContract(card, rule.copy(steps = listOf(step)))
        val rows = changed.forecast(card, today, false)
        assertEquals(160L, rows.first().interest)
        assertEquals(246L, rows[1].interest)
        assertEquals(1200, changed.effective(card, today).rate)
        assertEquals(2400, changed.effective(card, LocalDate.parse(step.date)).rate)
        assertEquals(rows.sumOf { it.interest }, changed.plan(Strategy.AVALANCHE)!!.interest)
        assertEquals(rows, changed.earlyOptions(card, 500, card.due, today)!!.lower.before)
        assertThrows(IllegalArgumentException::class.java) {
            book.withContract(card, rule.copy(steps = listOf(step, step)))
        }
    }

    @Test fun waivedFeeAndTariffChangeKeepRecordedAmounts() {
        val noFee = book.withContract(card, rule).withdraw(cash, 0, true)
        assertTrue(noFee.feeLinks.isEmpty())
        assertEquals(0L, noFee.entries.expenses())
        val another = cash.copy(id = "next")
        val edited = noFee.withdraw(another, 375, false).withContract(card, Contract())
        assertEquals(375L, edited.entries.expenses())
        assertEquals(103625L, edited.balance(account))
        assertEquals(4000L, edited.cardBalance(card).cash)
        assertEquals(noFee.entries, edited.cancel(another.id).active)
    }

    @Test fun twoStatementsShareOnePriorityWithdrawal() {
        val second = Statement(card.id, "2026-03-02", "2026-03-20", 6000)
        val changed = book.withContract(card, rule).post(cash).copy(statements = listOf(second))
        val rows = changed.forecast(card, today)
        assertEquals(listOf(0L, 5060L, 6000L), rows.map { it.extra })
        assertEquals(12000L, rows.sumOf { it.principal })
        assertEquals(0L, rows.last().remaining)
    }

    @Test fun loanForecastAndCalendarUseContractRate() {
        val loan = Debt("Кредит", 1500, 1500, 0, 1000, "2026-03-10")
        val changed = Book(debts = listOf(loan)).withContract(loan,
            Contract(steps = listOf(RateStep("2026-04-10", 2400))))
        assertEquals(10L, changed.forecast(loan, today).last().interest)
        assertEquals(510L, changed.calendar(today, today.plusMonths(2)).last().amount)
    }
}
