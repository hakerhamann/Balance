package ru.balance.domain

import java.time.YearMonth
import org.junit.Test
import org.junit.Assert.assertEquals

class JournalLoadTest {
    @Test fun severalYears() {
        val month = YearMonth.of(2026, 12)
        val wallet = Account("Тест", 100000000)
        val loans = List(20) { Debt("Тест $it", 100000, 100000, 1200, 10000, "2026-12-31") }
        for (size in listOf(1000, 10000, 50000)) {
            val rows = List(size) {
                Entry(Kind.EXPENSE, 100, wallet.id, month.atEndOfMonth().minusDays(it % 1826L).toString(), id = it.toString())
            }
            val book = Book(listOf(wallet), loans, rows)
            val samples = List(9) {
                val start = System.nanoTime()
                val view = book.overview(month)
                val chart = book.balanceSeries(month, month.atEndOfMonth())
                assertEquals(wallet.opening - size * 100L, view.balance)
                assertEquals(view.balance, chart.last())
                assertEquals(2000000L, view.debt)
                System.nanoTime() - start
            }
            println("journal $size medianNs " + samples.drop(2).sorted()[3])
        }
    }
}
