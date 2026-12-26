package ru.balance.domain

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class CardReviewTest {
    private val date = "2026-12-01"
    private val card = Debt("Карта",100000,0,1200,1000,date,"Кредитная карта",limit=100000,id="c")
    private val base = Book(listOf(Account("Счёт",id="a")),listOf(card))
    private val cash = Entry(Kind.WITHDRAWAL,5000,"a",date,debtId="c",id="cash")
    private val period = CardCycle(date,"2026-12-31","2027-01-05",50).period(0)

    @Test fun purchasesOnlyUseCreditOnce() {
        val own = Entry(Kind.PAYMENT,3000,"a",date,debtId="c")
        val item = Entry(Kind.EXPENSE,10000,"",date,debtId="c")
        val book = base.post(own).post(item).withdraw(cash,500,true)
            .post(item.copy(kind=Kind.REFUND,amount=1000,id="r"))
        assertEquals(6000L,book.review(card,period).amount)
        assertEquals(0L,book.review(card,period,setOf(item.id)).amount)
        val accepted = book.copy(statements=listOf(Statement("c","2026-12-31","2027-01-19",6000))).checked()
        assertEquals(book.totalDebt,accepted.totalDebt)
        assertEquals(0L,accepted.review(card,period).amount)
    }

    @Test fun linkedCorrectionIsAtomicAndRatesAreDated() {
        val book = base.withdraw(cash,500,true).setTariff(card,Tariff("2026-12-15",200,100,3000,200),true)
        assertEquals(0L,book.tariff(card,LocalDate.parse(date)).free)
        assertEquals(3000L,book.tariff(card,period.statement).free)
        val fee = book.entries.last()
        assertEquals(500L,fee.amount)
        fun Book.fix() = correctWithdrawal(this@CardReviewTest.cash,fee,6000,400,"2026-12-02","Чек")
        val fixed = book.fix()
        assertSame(fixed,fixed.fix())
        assertEquals(book.entries,fixed.revisions)
        assertEquals(6400L,fixed.totalDebt)
        assertEquals(400L,fixed.active.expenses())
        val cancelled = fixed.cancel(fee.id)
        assertEquals(0L,cancelled.totalDebt)
        assertEquals(0L,cancelled.active.expenses())
        assertEquals(0L,cancelled.cash)
    }

    @Test fun closedDebtKeepsSlotAndNewDebtGoesLast() {
        val other = card.copy(id="other",opening=3000)
        val third = other.copy(id="new")
        val book = base.withdraw(cash,0,true).copy(debts=listOf(other,card)).withOrder(listOf("c","other"))
        val closed = book.post(Entry(Kind.PAYMENT,5000,"a",date,debtId="c",id="p"))
            .copy(debts=book.debts+third).withOrder(listOf("new","other"))
        fun Book.ids() = plan(Strategy.CUSTOM,today=period.statement)!!.order.map { it.id }
        assertEquals(listOf("new","other"),closed.ids())
        assertEquals(listOf("c","new","other"),closed.cancel("p").ids())
    }
}
