package ru.balance.domain

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class PaydayTest {
    private val today = LocalDate.of(2027,1,1)
    private val wallet = Account("Тест",8635000)
    private val salary = Planned("Доход",Kind.INCOME,100,wallet.id,"Доход","2027-01-21")
    private val book = Book(accounts=listOf(wallet),plans=listOf(salary),
        debts=listOf(1245000L,520000L,1860000L,1525000L).mapIndexed { i,n ->
            Debt("Кредит",n*2,n*2,0,n,today.plusDays(i*5L).toString())
        })

    @Test fun control() {
        val forecast = book.payday(today)
        assertEquals(5150000L,forecast.obligations)
        assertEquals(listOf(7390000L,6870000L,5010000L,3485000L),forecast.steps.map { it.balance })
        assertEquals(174250L,forecast.daily)
        assertEquals(174200L,forecast.wholeRubles)
        val due = forecast.steps.first().event
        val payment = Entry(Kind.PAYMENT,due.amount,wallet.id,today.toString(),debtId=due.debtId)
        val paid = book.markPayment(due,payment,today)
        assertEquals(3485000L,paid.payday(today).free)
        assertEquals(paid,paid.markPayment(due,payment,today))
        assertEquals(forecast,paid.cancel(payment.id).payday(today))
        val partial = book.markPayment(due,payment.copy(amount=1),today)
        assertEquals(due.amount-1,partial.payday(today).steps.first().event.amount)
        assertEquals(forecast.free,partial.payday(today).free)
    }

    @Test fun chooseAndReserve() {
        val b = book.withPlan(salary.copy(id="other"))
        assertNull(b.payday(today).free)
        val forecast = b.payday(today,salary.id,reserve=8000000)
        assertEquals(today to 610000L,forecast.gap)
        assertEquals(0L,forecast.daily)
        assertEquals(-4515000L,forecast.free)
        assertNull(b.payday(today,once=today).daily)
        assertFalse(Book().payday(today,once=today).complete)
    }

    @Test fun noDoubleCountOnPayday() {
        val expense = salary.copy(id="rent",kind=Kind.EXPENSE)
        val b = book.withPlan(expense)
        val day = LocalDate.parse(salary.start)
        val before = b.payday(day)
        assertEquals(5150100L,before.obligations)
        assertEquals(before.free,b.confirmPlan(expense.id,day,day).payday(day).free)
    }

    @Test fun refundAndOverflow() {
        val rows = listOf(Entry(Kind.EXPENSE,1,wallet.id),Entry(Kind.REFUND,2,wallet.id))
        assertEquals(-1L,rows.expenseSlices().single().amount)
        assertThrows(ArithmeticException::class.java) {
            book.copy(accounts=listOf(wallet,Account("Другой",Long.MAX_VALUE))).payday(today)
        }
    }

    @Test fun overdueMovedAndSkipped() {
        val old=salary.copy(id="old",kind=Kind.EXPENSE,start="2026-12-10")
        val past=LocalDate.parse(old.start)
        val moved=book.withPlan(old).moveOccurrence(old.id,past,today.plusDays(2))
        assertEquals(5150200L,moved.payday(today).obligations)
        assertEquals(5150100L,moved.changeOccurrence(old.id,past.plusMonths(1),null).payday(today).obligations)
        val b=book.withPlan(old)
        val event=b.payday(today).steps.first().event
        assertEquals(past,event.date)
        val paid=b.confirmPlan(event,today)
        assertEquals(b.payday(today).free,paid.payday(today).free)
        assertEquals(paid,paid.confirmPlan(event,today))
    }

    @Test fun ownMoneyAndTransferredFunds() {
        val card=Debt("Карта",700000,100000,1000,10000,today.toString(),"Кредитная карта",
            limit=700000,grace="2027-01-03",graceAmount=100000,graceSince=today.toString())
        val other=Account("Второй",0)
        val b=book.copy(accounts=listOf(wallet,other),debts=listOf(card))
            .post(Entry(Kind.TRANSFER,500,wallet.id,today.toString(),toId=other.id))
        val forecast=b.payday(today)
        assertEquals(wallet.opening,forecast.liquid)
        assertEquals(10000L,forecast.obligations)
        assertEquals(8625000L,forecast.free)
        assertFalse(b.copy(debts=listOf(card.copy(payment=0))).payday(today).complete)
    }
}
