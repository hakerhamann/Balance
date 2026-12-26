package ru.balance.domain

import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class OverviewTest {
    @Test fun previousMonthExcludesLaterIncomeAndCancelledOperations() {
        val account = Account("Кошелёк", 4000)
        val income = Entry(Kind.INCOME, 2500, account.id, "2028-03-01")
        val expense = Entry(Kind.EXPENSE, 501, account.id, "2028-02-29")
        val book = Book(accounts = listOf(account)).post(income).post(expense)
        val month = YearMonth.of(2028, 2)
        assertEquals(3499L, book.overview(month).balance)
        assertEquals(-501L, book.overview(month).change)
        assertEquals(4000L, book.cancel(expense.id).overview(month).balance)
        assertEquals(5999L, book.overview(month.plusMonths(1)).balance)
    }

    @Test fun revolvingLimitDoesNotCountAsLoanPaidOff() {
        val loan = Debt("Кредит", 10000, 8000, 0, 500, "2027-01-01")
        val card = Debt("Карта", 100000, 900, 0, 500, "2027-01-02", "Кредитная карта", limit = 100000)
        val stats = Book(debts = listOf(loan, card)).overview(YearMonth.of(2026, 12))
        assertEquals(8900L, stats.debt)
        assertEquals(2000L, stats.repaid)
        assertEquals(10000L, stats.principal)
    }
}
