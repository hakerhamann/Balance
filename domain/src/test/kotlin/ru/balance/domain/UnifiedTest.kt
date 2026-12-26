package ru.balance.domain
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class UnifiedTest {
    private val day = LocalDate.parse("2024-01-31")
    private val loan = Debt("Кредит",10000000,10000000,1200,1000000,day.toString())
    private val base = Book(listOf(Account("Счёт",id="a")),listOf(loan))
    private fun paid(amount: Long, id: String) = Entry(Kind.PAYMENT,amount,"a",day.toString(),debtId=loan.id,id=id)
    @Test fun calendarAndScenariosAgree() {
        val full = base.post(paid(400000,"a")).post(paid(600000,"b"))
        val partial = full.cancel("b")
        assertEquals(600000L, partial.nextPayment(loan)!!.amount)
        assertEquals(600000L, partial.dailyForecast(day.plusDays(1), day.plusDays(1)).single().payments)
        assertEquals(600000L, partial.dashboardData(java.time.YearMonth.from(day),day.plusDays(1)).upcoming.first().amount)
        assertEquals(600000L, partial.forecast(loan,day).first().payment)
        assertEquals(100000L, partial.forecast(loan,day).first().interest)
        assertEquals(1000000L, base.post(paid(500000,"early|x")).nextPayment(loan)!!.amount)
        val rows = full.forecast(loan,day)
        assertEquals("2024-02-29", rows.first().date)
        assertEquals("2024-03-31", rows[1].date)
        assertEquals(90000L, rows.first().interest)
        assertEquals(rows, full.earlyOptions(loan,50000,"2024-02-29",day)!!.lower.before)
        Strategy.entries.forEach { assertEquals(rows.first().date, full.plan(it)!!.timeline.first().date) }
    }
}
