package ru.balance.domain

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class AdvisorRegressionTest {
    private val today=LocalDate.of(2028,2,29)
    private val loan=Debt("Заём",100000,100000,3660,12000,"2028-03-29",id="loan")
    private val bank=BankData(Bank.OTHER,Product.LOAN,Source.SCREEN,mapOf(
        Field.AS_OF to "2028-02-19",Field.PRINCIPAL to "1000"))
    private val book=Book(debts=listOf(loan),bankHistory=mapOf("loan" to listOf(Observation(bank,"seed",0,0,null))))
    @Test fun sameInterestFromSnapshot() {
        val q=book.quote(loan,10000,today.toString(),today)
        assertEquals(1000L,q.charges)
        val first=book.months(today,10000,false,Aim.SAVE,today).first()
        assertEquals(q.left,first.left)
    }
    @Test fun singlePaymentCannotProtectTwoWindows() {
        val d=loan.copy(type="Кредитная карта",limit=100000)
        val windows=listOf(Window(WindowType.PURCHASES,"2028-03-05",1000),
            Window(WindowType.REFINANCE,"2028-03-05",2000))
        val x=bank.copy(product=Product.CARD,windows=windows)
        val b=Book(debts=listOf(d),bankHistory=mapOf(d.id to listOf(Observation(x,"seed",1,0,null))))
        for(n in 2999L..3001L) assertEquals((3000-n).coerceAtLeast(0),b.quote(d,n,today.toString(),today).grace)
    }
    @Test fun cashAloneCannotFundMissingIncome() {
        val b=Book(accounts=listOf(Account("Счёт",1000)),debts=listOf(loan))
        assertEquals(0L,b.advise(20000,today,today).used)
    }
    @Test fun lateScheduleCannotGiveFalseDeadline() {
        val d=loan.copy(rate=0,payment=100000)
        val b=Book(debts=listOf(d))
        assertEquals(100000L,b.goalAmount(1,0,today,today))
    }
    @Test fun nonMonotoneFeeBreak() {
        assertEquals(211L,candidateAmount(1000,listOf(212)) { it==211L || it>=900 })
        assertEquals(8L,candidateAmount(50,emptyList()) { it==8L || it==19L })
    }
    @Test fun controlBalancesWithoutBreakdown() {
        assertEquals(123L,Point("2028-03-29",1000,balance=9123).costAt(10000,500))
        assertThrows(IllegalArgumentException::class.java) {
            Point("2028-03-29",1000,balance=8500).costAt(10000,500)
        }
    }
    @Test fun locksAndExclusionsSurviveProjection() {
        val b=Book(debts=listOf(loan,loan.copy(id="other")))
        val rows=b.months(today,20000,true,Aim.SAVE,today,locks=mapOf("loan" to 1234),excluded=setOf("other"))
        assertEquals(mapOf("loan" to 1234L),rows.first().amounts)
        assertFalse(rows.any { "other" in it.amounts })
        assertThrows(IllegalArgumentException::class.java) { b.advise(20000,today,today,locks=mapOf("absent" to 1)) }
    }
    @Test fun futurePlanDoesNotPostAndPartialReversalRestoresRemainder() {
        val b=Book(accounts=listOf(Account("Счёт",200000,id="wallet")),debts=listOf(loan))
        val date=today.plusDays(2)
        val amounts=mapOf("loan" to 10000L)
        val next=b.scheduleContributions(date,amounts,1,today)
        val plan=next.savedPlans.single()
        assertTrue(next.entries.isEmpty())
        assertEquals(b.totalDebt,next.totalDebt)
        assertEquals(b.cash,next.cash)
        assertThrows(IllegalArgumentException::class.java) { next.scheduleContributions(date,amounts,2,today) }
        fun Book.pay(id:String,n:Long)=recordContribution(loan,"wallet",n,0,date,date,"",id,plan.id)
        val partial=next.pay("one",4000)
        assertEquals(partial,partial.pay("one",4000))
        assertThrows(IllegalArgumentException::class.java) { partial.pay("two",4000) }
        assertThrows(IllegalArgumentException::class.java) { partial.pay("two",6001) }
        assertEquals(6000L,plan.remaining(partial)["loan"])
        val full=partial.pay("two",6000)
        assertEquals(0L,plan.remaining(full)["loan"])
        assertEquals(4000L,plan.remaining(full.cancel(full.entries.first().id))["loan"])
        assertTrue(full.removeDebt(loan).savedPlans.isEmpty())
    }
    @Test fun answersAreScopedAndErasedWithDebt() {
        val b=Book(debts=listOf(loan)).answer(loan,today,1,Reply.LATER).answer(loan,today.plusDays(1),2,Reply.UNKNOWN)
        assertEquals(listOf("2028-02","2028-03"),b.answers.map { it.period })
        assertEquals(book.entries,b.entries)
        assertTrue(b.removeDebt(loan).answers.isEmpty())
    }
    @Test fun duplicateWithNewExternalIdAndForeignPatch() {
        val raw=java.io.File("../examples/import/loan-v2.json").readText()
        val b=BalanceImport.read(raw.toByteArray(),Book(members=listOf("Муж","Жена"))).preview(1).result.book
        val renamed=raw.replace("sample-v2","renamed").replace("husband-consumer","renamed-debt")
        assertTrue(runCatching { BalanceImport.read(renamed.toByteArray(),b).preview(2) }.isFailure)
        val changed=b.copy(debts=listOf(b.debts.single().copy(owner="Жена")))
        assertTrue(runCatching { changed.clarify(changed.debts.single(),2,today,2,LocalDate.now()) }.isFailure)
    }
    @Test fun largePortfolio() {
        val b=Book(debts=List(64) { loan.copy(id="p$it",rate=1000+it) })
        val runtime=Runtime.getRuntime()
        val start=System.nanoTime()
        val advice=b.advise(200000,today,today,Aim.SAVE)
        assertEquals(200000L,advice.reserve+advice.shares.sumOf { it.quote.applied+it.quote.fee })
        println("64 договора, мс="+(System.nanoTime()-start)/1000000+", занято heap JVM, байт="+
            (runtime.totalMemory()-runtime.freeMemory()))
    }
    @Test fun eightIndependentBalancesAndCombined() {
        val debts=List(8) { i -> loan.copy(id="p$i",rate=0,
            type=when(i) { 3 -> "Автокредит"; in 4..7 -> "Кредитная карта"; else -> "Кредит" },
            limit=if(i>=4) 200000 else 0) }
        val history=debts.mapIndexed { i,d ->
            val x=bank.copy(product=if(i>=4) Product.CARD else if(i==3) Product.AUTO else Product.LOAN,
                values=bank.values+mapOf(Field.MINIMUM to "100",Field.PAID to "20")+
                    when(i) {
                        4 -> mapOf(Field.CASH to "100")
                        7 -> mapOf(Field.DUE to loan.due,Field.GRACE to "250",Field.STOP to "150")
                        else -> emptyMap()
                    },
                rules=if(i==1) setOf(Rule.DIFFERENTIATED) else emptySet(),
                points=if(i==2 || i==3) listOf(Point(loan.due,12000,balance=88000)) else emptyList(),
                windows=if(i==5) listOf(Window(WindowType.PURCHASES,loan.due,10000),
                    Window(WindowType.REFINANCE,loan.due,15000)) else emptyList())
            d.id to listOf(Observation(x,"p$i",1,0,null))
        }.toMap()
        val all=Book(debts=debts,bankHistory=history)
        for((i,d) in debts.withIndex()) {
            val one=Book(debts=listOf(d),bankHistory=mapOf(d.id to history.getValue(d.id)))
            val q=one.quote(d,10001,today.toString(),today)
            assertEquals(89999L,q.left)
            assertEquals(q,all.quote(d,10001,today.toString(),today))
            assertEquals(q.left,one.months(today,10001,false,Aim.SAVE,today).first().left)
            if(i<4) assertEquals(88000L,q.before.first().remaining)
            if(i>=4) assertEquals(0L,q.minimum)
            if(i==4) assertEquals(10000L,one.cardBalance(d).cash)
            if(i==5 || i==7) assertEquals(14999L,q.grace)
        }
        assertEquals(800000L,all.totalDebt)
    }

    @Test fun mandatoryPaymentUsesOnlyUnpaidPart() {
        val d=loan.copy(type="Кредитная карта",limit=200000,due=today.toString(),payment=12000)
        val b=Book(debts=listOf(d))
        assertEquals(88000L,b.months(today,10000,false,Aim.SAVE,today).first().left)
        assertEquals(87000L,b.months(today,13000,false,Aim.SAVE,today).first().left)
    }
    @Test fun fiveObjectivesAgainstSmallCompleteGrid() {
        // Без процентов и с единственным платежом на договор срок равен 0 или 1.
        val a=loan.copy(initial=7,opening=7,rate=0,payment=7,id="a")
        val b=a.copy(initial=11,opening=11,payment=11,id="b")
        val both=Book(debts=listOf(a,b))
        for(budget in 1L..18L) {
            val feasible=(0L..7L).flatMap { x -> (0L..11L).filter { x+it<=budget }.map { y -> x to y } }
            for(aim in Aim.entries.take(5)) {
                val result=both.advise(budget,today,today,aim)
                val allocated=result.shares.associate { it.debt.id to it.quote.applied }
                val split=(allocated["a"] ?: 0L) to (allocated["b"] ?: 0L)
                fun score(v:Pair<Long,Long>)=when(aim) {
                    Aim.COUNT -> listOf(v.first==7L,v.second==11L).count { it }.toLong()
                    Aim.FAST -> if(v.first+v.second==18L) 0L else -1L
                    else -> v.first+v.second
                }
                assertTrue(split in feasible)
                assertEquals(feasible.maxOf(::score),score(split))
                if(aim==Aim.LOAD) assertEquals(budget,result.shares.sumOf { it.quote.drop })
            }
        }
    }

    @Test fun actualPaymentsInSeparateWindows() {
        val d=loan.copy(type="Кредитная карта",limit=150000)
        val windows=listOf(Window(WindowType.PURCHASES,"2028-02-20",1000),
            Window(WindowType.PURCHASES,"2028-03-01",2000,"2028-02-23"))
        val x=bank.copy(product=Product.CARD,windows=windows)
        val b=Book(debts=listOf(d),bankHistory=mapOf(d.id to listOf(Observation(x,"q",1,0,null))),
            entries=listOf(Entry(Kind.PAYMENT,500,"a","2028-02-22",debtId=d.id),
                Entry(Kind.PAYMENT,701,"a","2028-02-25",debtId=d.id,interest=1)))
        assertEquals(listOf(1000L,1300L),b.graceLines(d,today).map { it.required })
    }
}
