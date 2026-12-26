package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class UpdatesTest {
    private val wallet = Account("Тест", 100000)
    private val loan = Debt("Тест", 100000, 100000, 0, 10000, "2024-01-31")
    private val book = Book(listOf(wallet), listOf(loan))

    @Test fun startDayAndTransfers() {
        val month = YearMonth.of(2024, 2)
        val second = Account("Другой")
        val dated = book.copy(accounts = listOf(wallet, second), accountStarts = mapOf(wallet.id to "2024-02-29"))
        assertEquals(0L, dated.overview(month.minusMonths(1)).balance)
        assertEquals(100000L, dated.overview(month).change)
        assertEquals(0L, dated.netWorth(month))
        assertEquals(-100000L, dated.netWorth(month.minusMonths(1)))
        assertEquals(100000L, book.overview(month.minusMonths(1)).balance)
        val transfer = Entry(Kind.TRANSFER, 50, second.id, "2024-02-28", toId = wallet.id)
        assertThrows(IllegalArgumentException::class.java) { dated.post(transfer) }
        val posted = dated.post(transfer.copy(date = "2024-02-29"))
        assertEquals(100000L, posted.balanceSeries(month, month.atEndOfMonth()).last())
        assertEquals(0L, posted.overview(month).expenses)
    }

    @Test fun twoPaymentsCancelAndEarly() {
        val payment = Entry(Kind.PAYMENT, 4000, wallet.id, loan.due, debtId = loan.id)
        val early = book.post(payment.copy(date = "2024-01-30", id = "early"))
        assertEquals(10000L, early.nextPayment(loan)!!.amount)
        val extra = early.post(payment.copy(id = "early|x"))
        assertEquals(10000L, extra.nextPayment(loan)!!.amount)
        val half = early.post(payment)
        assertEquals(6000L, half.nextPayment(loan)!!.amount)
        val full = half.post(payment.copy(amount = 7000, id = "second"))
        assertEquals("2024-02-29", full.nextPayment(loan)!!.date.toString())
        assertEquals(6000L, full.cancel("second").nextPayment(loan)!!.amount)
        assertEquals("2024-01-31", full.debts.single().due)
    }

    @Test fun revisionIsAtomicAndIdempotent() {
        val row = Entry(Kind.EXPENSE, 100, wallet.id)
        val change = row.copy(amount = 250)
        val result = book.post(row).revise(row, change)
        assertSame(result, result.revise(row, change))
        assertEquals(listOf(row), result.revisions)
        assertEquals(99750L, result.cash)
        assertEquals(book.cash, result.cancel(row.id).cash)
        assertThrows(IllegalArgumentException::class.java) { result.revise(change, change.copy(amount = -1)) }
    }

    @Test fun statementEndAndLeapDay() {
        val cycle = CardCycle("2024-01-01", "2024-01-31", "2024-02-10", 50, true)
        assertEquals("2024-02-29", cycle.period(1).statement.toString())
        assertEquals("2024-03-01", cycle.period(2).start.toString())
        assertEquals("2024-03-21", cycle.period(1).deadline.toString())
        assertEquals("2025-02-28", cycle.period(13).statement.toString())
    }

    @Test fun denominatorsRoundingAndRateStep() {
        val date = LocalDate.of(2024, 2, 29)
        val rule = Contract(steps = listOf(RateStep(date.toString(), 2000)))
        fun interest(basis: Int, daily: Boolean = false) =
            rule.charge(loan.copy(rate = 1000), 100000, 0, 0, date.minusDays(3), date, true, Accrual(basis, daily))
        assertEquals(109L, interest(0))
        assertEquals(110L, interest(365))
        assertEquals(111L, interest(360))
        assertEquals(109L, interest(365, true))
    }
}
