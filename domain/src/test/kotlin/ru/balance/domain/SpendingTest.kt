package ru.balance.domain

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class SpendingTest {
    private val today = LocalDate.of(2024, 3, 31)
    private val account = Account("Кошелёк")
    private val original = Book(accounts = listOf(account), members = listOf("Иван", "Анна"))
    private fun expense(date: String, amount: Long, category: String = "Дом", who: String = "Анна") =
        Entry(Kind.EXPENSE, amount, account.id, date, category, who)

    @Test fun comparesEqualDaysAcrossLeapFebruaryAndKeepsMonthTotal() {
        val book = original.post(expense("2024-02-29", 300))
            .post(expense("2024-03-29", 200)).post(expense("2024-03-31", 400).copy(spontaneous = true))
        val review = book.reviewSpending(today)
        assertEquals(29, review.current.through.dayOfMonth)
        assertEquals(-100L, review.change)
        assertEquals(600L, review.month.net)
        assertEquals(400L, review.month.unplanned)
        assertEquals("66.7", review.month.unplannedPercent?.toPlainString())
    }

    @Test fun separatesMembersAndExcludesCancelledOrFutureExpenses() {
        val first = expense("2024-03-02", 300)
        val journal = original.post(first).post(first)
            .post(expense("2024-03-03", 400, who = "Иван"))
            .post(expense("2024-03-19", 500))
            .post(expense("2024-03-04", 600).copy(kind = Kind.INCOME))
        val date = today.withDayOfMonth(10)
        assertEquals(700L, journal.reviewSpending(date).month.net)
        assertEquals(300L, journal.reviewSpending(date, "Анна").month.net)
        assertTrue(journal.cancel(first.id).reviewSpending(date, "Анна").categories.isEmpty())
        assertNull(journal.reviewSpending(date).change)
        assertNull(original.reviewSpending(date).month.unplannedPercent)
    }

    @Test fun refundsDoNotInflateImpulseShareOrChangePurchaseFlags() {
        val book = original.post(expense("2024-03-03", 125).copy(spontaneous = true))
            .post(expense("2024-03-03", 375))
            .post(expense("2024-03-04", 800).copy(kind = Kind.REFUND))
        val period = book.reviewSpending(today).month
        assertEquals(-300L, period.net)
        assertEquals(125L, period.unplanned)
        assertEquals("25.0", period.unplannedPercent?.toPlainString())
    }

    @Test fun cardPaymentDoesNotDuplicatePurchaseAndPlanWarnsBeforeOverspending() {
        val card = Debt("Карта", 1000, 0, 0, 300, today.toString(), "Кредитная карта", limit = 1000)
        val expected = Planned("Обед", Kind.EXPENSE, 80, account.id, "Дом", today.toString())
        val purchased = original.copy(debts = listOf(card), limits = mapOf("Дом" to 350L))
            .withPlan(expected)
            .post(expense("2024-03-16", 300).copy(accountId = "", debtId = card.id))
            .post(Entry(Kind.PAYMENT, 300, account.id, today.toString(), debtId = card.id))
        val before = purchased.budget(today).allowances.single()
        assertEquals(300L, purchased.reviewSpending(today).month.net)
        assertEquals(300L, before.used)
        assertEquals(-30L, before.free)
        val posted = purchased.confirmPlan(expected.id, today, today)
        assertEquals(380L, posted.reviewSpending(today).month.net)
        val after = posted.budget(today).allowances.single()
        assertEquals(380L, after.used)
        assertEquals(0L, after.reserved)
        assertEquals(before.free, after.free)
    }

    @Test fun ordersChangesAcrossNewYearAndIncludesDisappearingCategories() {
        val book = original.post(expense("2023-12-01", 100)).post(expense("2023-12-05", 200, "Отдых"))
            .post(expense("2024-01-03", 190)).post(expense("2024-01-04", 120, "Кафе"))
            .post(expense("2023-12-15", 900))
        val report = book.reviewSpending(LocalDate.of(2024, 1, 10))
        assertEquals(listOf("Кафе","Дом","Отдых"), report.categories.map { it.category })
        assertEquals(listOf(120L, 90L, -200L), report.categories.map { it.change })
        assertEquals(10L, report.change)
    }
}
