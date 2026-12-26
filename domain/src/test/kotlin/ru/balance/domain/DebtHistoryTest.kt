package ru.balance.domain

import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class DebtHistoryTest {
    private val now = YearMonth.of(2026, 1)

    @Test fun closingDebtOmitsInterestAndCancelledCardPurchases() {
        val account = Account("Кошелёк")
        val loan = Debt("Кредит", 10000, 10000, 1200, 1000, "2025-12-31")
        val card = Debt("Карта", 10000, 0, 2600, 600, "2026-01-10", "Кредитная карта", limit = 10000)
        val purchase = Entry(Kind.EXPENSE, 400, "", "2026-01-01", debtId = card.id)
        val book = Book(accounts = listOf(account), debts = listOf(loan, card))
            .post(Entry(Kind.PAYMENT, 1000, account.id, "2025-12-31", debtId = loan.id, interest = 100))
            .post(purchase)
        assertEquals(9100L, book.closingDebt(now.minusMonths(1), now))
        assertEquals(9500L, book.closingDebt(now, now))
        assertEquals(9100L, book.cancel(purchase.id).closingDebt(now, now))
        assertNull(book.closingDebt(now.plusMonths(1), now))
        assertNull(Book().closingDebt(now, now))
    }
}
