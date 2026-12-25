package ru.balance.domain

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class BudgetTest {
    private val today = LocalDate.of(2026, 1, 25)
    private val account = Account("Кошелёк", 1000)
    private val expense = Planned("Обед", Kind.EXPENSE, 300, account.id, "Дом", today.toString())
    private val income = Planned("Аванс", Kind.INCOME, 900, account.id, "Доход", today.toString())
    private val book = Book(accounts = listOf(account), limits = mapOf("Дом" to 250L), plans = listOf(expense, income))

    @Test fun plannedIncomeDoesNotDuplicateMonthlyTarget() {
        assertEquals(600L, book.budget(today).free)
        assertEquals(700L, book.copy(incomePlan = 1000).budget(today).free)
        assertEquals(-50L, book.budget(today).allowances.single().free)
        assertEquals(1000L, book.cash)
    }

    @Test fun paymentsAndExpensesCountSeparatelyFromTransfers() {
        val loan = Debt("Кредит", 100, 100, 0, 100, today.plusDays(2).toString())
        val result = book.copy(debts = listOf(loan))
            .post(Entry(Kind.EXPENSE, 30, account.id, today.toString(), "Дом"))
            .post(Entry(Kind.REFUND, 10, account.id, today.toString(), "Дом"))
            .budget(today)
        assertEquals(480L, result.free)
        assertEquals(20L, result.allowances.single().used)
    }

    @Test fun creditPurchaseAndRepaymentOnlyReduceFreeBudgetOnce() {
        val card = Debt("Карта", 1000, 0, 0, 300, today.toString(), "Кредитная карта", limit = 1000)
        val bought = book.copy(plans = emptyList(), debts = listOf(card), incomePlan = 1000)
            .post(Entry(Kind.EXPENSE, 300, "", today.toString(), "Дом", debtId = card.id))
        assertEquals(700L, bought.budget(today).free)
        assertEquals(300L, bought.budget(today).allowances.single().used)
        val paid = bought.post(Entry(Kind.PAYMENT, 300, account.id, today.toString(), debtId = card.id))
        assertEquals(700L, paid.budget(today).free)
        assertEquals(700L, paid.cash)
    }

    @Test fun goalsNeverCreateCash() {
        val goal = Goal("Резерв", 1000, 99, "2026-03-01")
        assertEquals(301L, goal.monthlySaving(today))
        val saved = book.copy(goals = listOf(goal)).contribute(goal.id, 500)
        assertEquals(book.cash, saved.cash)
        assertEquals(599L, saved.goals.single().saved)
        assertThrows(IllegalArgumentException::class.java) { saved.contribute(goal.id, 402) }
    }
}
