package ru.balance.domain

import java.time.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class FinanceTest {
    private val a = Account("А", 20_000)
    private val b = Account("Б")
    private val loan = Debt("Кредит", 200_000, 100_000, 1200, 10_000, "2024-01-31")
    private val card = loan.copy(type = "Кредитная карта", opening = 0, limit = 10_000, id = "k")
    private val book = Book(accounts = listOf(a, b), debts = listOf(loan, card))

    @Test fun cardBarShowsUnusedLimit() {
        assertEquals(10000L, book.availableCredit(card))
        assertEquals(100L, book.availableCredit(card.copy(opening=9900L)))
        assertEquals(0L, book.availableCredit(card.copy(opening=10100L)))
    }

    @Test fun demoIsReconciledAndSerializable() {
        val sample = demo(LocalDate.parse("2026-01-01"))
        assertEquals(22_905_000L, sample.cash)
        assertEquals(52_164_083L, sample.totalDebt)
        val current = sample.active.filter { it.date.startsWith("2026-01") }
        assertEquals(5_361_000L, current.expenses())
        assertEquals(18_500_000L, current.income())
        assertEquals(sample, Json.decodeFromString<Book>(Json.encodeToString(sample)))
        assertTrue(sample.debts.all { schedule(it, sample.remaining(it)).last().remaining == 0L })
    }

    @Test fun transferIsNeutralAndIdempotent() {
        val tx = Entry(Kind.TRANSFER, 500, a.id, toId = b.id)
        val next = book.post(tx).post(tx)
        assertEquals(1, next.entries.size)
        assertEquals(book.cash, next.cash)
        assertEquals(500L, next.balance(b))
        assertEquals(0L, next.entries.income())
        assertEquals(0L, next.entries.expenses())
        assertThrows(IllegalArgumentException::class.java) { next.post(tx.copy(amount = 100)) }
        assertEquals(0L, next.cancel(tx.id).post(tx).balance(b))
    }

    @Test fun paymentSplitsPrincipalAndInterest() {
        val tx = Entry(Kind.PAYMENT, 10_000, a.id, debtId = loan.id, interest = 1000)
        val next = book.post(tx)
        assertEquals(91_000L, next.remaining(loan))
        assertEquals(10_000L, next.balance(a))
        assertEquals(0L, next.entries.expenses())
        assertThrows(IllegalArgumentException::class.java) { book.post(tx.copy(amount = 200_000)) }
    }

    @Test fun cardLimitIsNotCashAndPaymentIsNotAnExpense() {
        assertEquals(20_000L, book.cash)
        val buy = Entry(Kind.EXPENSE, 9000, "", debtId = card.id)
        val paid = book.post(buy).post(Entry(Kind.PAYMENT, 9000, a.id, debtId = card.id))
        assertEquals(0L, paid.remaining(card))
        assertEquals(9000L, paid.active.expenses())
        assertEquals(11_000L, paid.cash)
        val returned = paid.post(Entry(Kind.REFUND, 9000, "", debtId = card.id))
        assertEquals(book.cash, returned.cash)
        assertEquals(0L, returned.active.expenses())
        assertThrows(IllegalArgumentException::class.java) { book.post(buy.copy(amount = 10_001)) }
    }

    @Test fun repaymentConservesPrincipal() {
        val rows = schedule(loan, loan.opening)
        assertEquals(1000L, rows.first().interest)
        assertEquals("2024-02-29", rows[1].date)
        assertEquals("2024-03-31", rows[2].date)
        val shorter = schedule(loan, loan.opening, 30_000)
        val lower = schedule(loan, loan.opening, 30_000, true)
        assertTrue(shorter.size < rows.size)
        assertEquals(rows.size, lower.size)
        assertTrue(lower[1].payment < loan.payment)
        for (result in listOf(rows, shorter, lower, differentiated(loan.opening, loan.rate, 12, LocalDate.now()))) {
            assertEquals(loan.opening, result.sumOf { it.principal })
            assertEquals(0L, result.last().remaining)
        }
        assertTrue(schedule(loan.copy(payment = 999), loan.opening).isEmpty())
    }

    @Test fun strategiesAndInterest() {
        val family = book.copy(debts = listOf(loan, card.copy(rate = 300, opening = 5000)))
        val high = family.plan(Strategy.AVALANCHE)!!
        assertEquals(loan, high.order.first())
        assertEquals(card.id, family.plan(Strategy.SNOWBALL)!!.order.first().id)
        assertTrue(family.plan(Strategy.AVALANCHE, 2000)!!.interest < high.interest)
        assertEquals(1157, family.weightedRate)
    }

    @Test fun precision() {
        assertEquals(12345L, parseMoney("123,45"))
        assertNull(parseMoney("0.001"))
        assertEquals(1L, MonthlyInterest.charge(50, 1200, LocalDate.now()))
        assertEquals(500L, annuity(6000, 0, 12))
    }
}
