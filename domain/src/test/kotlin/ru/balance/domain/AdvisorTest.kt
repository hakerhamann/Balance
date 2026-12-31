package ru.balance.domain

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class AdvisorTest {
    private val today = LocalDate.of(2028,2,29)
    private val debt = Debt("Тест",100000,100000,1200,11000,"2028-03-29",id="test")
    private val data = BankData(Bank.OTHER,Product.LOAN,Source.SCREEN,mapOf(
        Field.AS_OF to today.toString(), Field.PRINCIPAL to "1000", Field.INTEREST to "10"))
    private val book = Book(listOf(Account("Счёт",200000)),listOf(debt),
        bankHistory=mapOf(debt.id to listOf(Observation(data,"test",1,0,null))))

    @Test fun oldCalculatorRejectsValidDayBeforeDateParsing() {
        assertEquals(101000L,book.liability(debt))
        assertFalse(book.canForecast(debt))
        assertNull(book.earlyOptions(debt,15000,today.toString(),today))
    }

    @Test fun chargesAreNotPrincipal() {
        assertEquals(Issue.FORMAT,book.quote(debt,1,"2027-02-29",today).issue)
        assertEquals(Issue.PAST,book.quote(debt,1,"2028-02-28",today).issue)
        for(n in 999L..1001L) assertEquals(maxOf(0L,n-1000),book.quote(debt,n,today.toString(),today).body)
        assertEquals(101000L,book.quote(debt,200000,today.toString(),today).applied)
        val zero=book.quote(debt,0,today.toString(),today)
        assertEquals(zero.before,zero.after)
        assertEquals(101000L,book.totalDebt)
    }

    @Test fun conservationAndUndo() {
        val b=book.copy(bankHistory=emptyMap())
        val account=b.accounts.single().id
        val after=b.recordContribution(debt,account,15000,1000,today,today,"Я","id")
        assertEquals(86000L,after.totalDebt)
        assertEquals(185000L,after.cash)
        assertEquals(after,after.recordContribution(debt,account,15000,1000,today,today,"Я","id"))
        assertTrue(runCatching { after.recordContribution(debt,account,15000,1000,today,today,"Я","other") }.isFailure)
        assertEquals(b.cash,after.cancel("early|id").cash)
        assertEquals(b.totalDebt,after.cancel("early|id").totalDebt)
        assertTrue(runCatching { b.recordContribution(debt,account,15000,0,today.plusDays(1),today,"Я","future") }.isFailure)
    }

    @Test fun eightProducts() {
        val debts=(1..8).map { debt.copy(id="d$it",type=if(it>4) "Кредитная карта" else "Кредит",limit=200000) }
        val b=book.copy(debts=debts,bankHistory=debts.associate { it.id to book.observations("test") })
        for(aim in Aim.entries) {
            val result=b.advise(150000,today,today,aim,mapOf("d1" to 30000L),setOf("d2"))
            assertEquals(150000L,result.reserve+result.shares.sumOf { it.quote.applied })
            assertTrue(result.shares.none { it.debt.id=="d2" })
            assertEquals(result,b.advise(150000,today,today,aim,mapOf("d1" to 30000L),setOf("d2")))
        }
        assertEquals(808000L,b.totalDebt)
        assertTrue(b.entries.isEmpty())
    }

    @Test fun patchAndRevision() {
        val b=BalanceImport.read(java.io.File("../examples/import/loan-v2.json").readBytes(),
            Book(members=listOf("Муж","Жена"))).preview(1).result.book
        val d=b.debts.single()
        val patch=java.io.File("../examples/patch-v2.json").readText().replace("00000000-0000-0000-0000-000000000000",b.imports.single().batch).toByteArray()
        val next=BalanceImport.read(patch,b).preview(2).result.book
        assertEquals(b.debts,next.debts)
        assertEquals(b.entries,next.entries)
        assertEquals("TERM",next.repaymentRules(d)["method"])
        assertEquals("10000",next.repaymentRules(d)["minimumExtra"])
        assertEquals(next,BalanceImport.read(patch,next).preview(3).result.book)
        assertTrue(runCatching { BalanceImport.read(patch,Book()).preview(0) }.isFailure)
        val changed=b.clarify(d,2,today,2,LocalDate.now())
        assertEquals("PAYMENT",changed.repaymentRules(d)["method"])
        val codec=kotlinx.serialization.json.Json { encodeDefaults=true }
        val text=codec.encodeToString(Book.serializer(),changed)
        val file=java.io.File("build/fixtures/rules-v2.json")
        file.parentFile!!.mkdirs()
        file.writeText(text)
        java.io.File(file.parentFile,"compatible.json").writeText(codec.encodeToString(Book.serializer(),changed.copy(answers=emptyList())))
        assertEquals(changed,codec.decodeFromString<Book>(text).checked())
        assertTrue(runCatching { BalanceImport.read(patch,changed).preview(3) }.isFailure)
    }

    @Test fun smallSearchAgainstIndependentEnumeration() {
        val debts=listOf(9L,11L,18L).map { debt.copy(opening=it,initial=it,id=it.toString(),rate=0,payment=2) }
        val b=Book(debts=debts)
        for(n in listOf(10,19,20,21,30)) {
            var best=0
            for(a in 0..9) for(c in 0..11) for(e in 0..18) if(a+c+e<=n)
                best=maxOf(best,listOf(a==9,c==11,e==18).count { it })
            val result=b.advise(n.toLong(),today,today,Aim.COUNT)
            assertEquals(best,result.shares.count { it.quote.left==0L })
            assertEquals(0L,result.saving)
            assertEquals(n.toLong(),result.reserve+result.shares.sumOf { it.quote.applied })
        }
    }

    @Test fun cardThresholdAndPaidMinimum() {
        val card=debt.copy(type="Кредитная карта",limit=150000)
        val x=data.copy(product=Product.CARD,values=data.values+mapOf(Field.MINIMUM to "100",
            Field.PAID to "100",Field.GRACED to "50",Field.GRACE to "250",Field.DUE to "2028-03-05"),
            windows=listOf(Window(WindowType.PURCHASES,"2028-03-05",25000)))
        val b=book.copy(debts=listOf(card),bankHistory=mapOf(card.id to listOf(Observation(x,"test",1,0,null))))
        for(date in listOf("2028-02-29","2028-03-01","2028-03-05")) for(n in 24999L..25001L) {
            val q=b.quote(card,n,date,today)
            assertEquals(0L,q.minimum)
            assertEquals(maxOf(25000L-n,0),q.grace)
            assertEquals(n,q.body+q.charges)
            assertEquals(101000L-n,q.left)
        }
        assertEquals(Issue.STALE,b.quote(card,10000,"2028-03-06",today).issue)
        assertNull(b.quote(card,10000,"2028-03-06",today).minimum)
    }

    @Test fun redirectedMoneyStartsNextMonth() {
        val a=debt.copy(initial=10000,opening=10000,rate=0,payment=1000)
        val b=a.copy(id="other",initial=50000,opening=50000)
        val base=Book(debts=listOf(a,b))
        val rows=base.months(today,10000,true,Aim.SMALL,today)
        assertEquals(10000L,rows.first().amounts.values.sum())
        assertEquals(11000L,rows[1].amounts.values.sum())
        assertEquals(0L,rows.last().left)
        assertEquals(10000L,base.goalAmount(3,0,today,today))
        assertEquals(60000L,base.goalAmount(1,0,today,today))
        assertNull(base.goalAmount(0,100000,today,today))
    }
}
