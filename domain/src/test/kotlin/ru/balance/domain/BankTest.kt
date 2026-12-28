package ru.balance.domain

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import ru.balance.domain.Field.*

class BankTest {
    private val today=LocalDate.parse("2025-01-01")
    private fun read(text: String)=BankParser.parse(listOf(Page(text)),"lab")
    private fun parse(text: String)=read(text).single().data
    private fun save(data: BankData)=Book().applyBank(listOf(Proposal(data,"Я",verified=true)),0).book
    private val card="СберКарта;На дату 01.01.2025;Кредитный лимит 40 000;Основной долг 39 500;Начисленные проценты 120;Вся задолженность 39 620;Доступно 500"
    private val offer="Сбербанк Потребительский кредит;Номер договора TEST0001;На дату 01.01.2025;Основной долг 10 000;Ставка 0%;Ежемесячный платеж 1000;Дата платежа 31.01.2025"
    @Test fun contract() {
        val x=parse("Сбербанк Индивидуальные условия потребительского кредита;ПСК 35,123%;1. Сумма кредита 34 000,65;2. Срок кредита 25 месяцев;4. Номинальная ставка 35,10%;6. Ежемесячный платёж 1550;Паспорт 999999")
        assertEquals("35.123",x[APR])
        assertEquals(3510L,x.amount(RATE))
        assertEquals("25",x[MONTHS_COUNT])
        assertEquals(3400065L,x.amount(INITIAL))
        assertEquals(155000L,x.amount(PAYMENT))
        assertFalse(x.toString().contains("999999"))
    }
    @Test fun certificate() {
        val x=read("Сбербанк Справка;По состоянию на 1 марта 2025;Дата формирования 03.03.2025;Потребительский кредит;Задолженность 120;Потребительский кредит;Задолженность 130;Кредитная карта;Задолженность 510;Итого 760")
        assertEquals(3,x.size)
        assertTrue(x.all { it.data.day=="2025-03-01" && it.data[DOCUMENT]=="2025-03-03" && it.warnings.isEmpty() })
        assertEquals(Product.CARD,x.last().data.product)
        assertNull(x.first().data.principal)
    }
    @Test fun postponement() {
        val x=parse("$offer;Количество переносов 2;Первоначальная дата окончания 31.10.2025;Дата окончания 31.12.2025;Отсрочка")
        val b=save(x)
        assertEquals("2",x[POSTPONED])
        assertNotEquals(x[ORIGINAL_END],x[END])
        assertTrue(b.forecast(b.debts.single(),today).isEmpty())
    }
    @Test fun targetsAndPrincipal() {
        val x=parse("$card;Минимальный платёж 650 до 23.01.2025;Тело в минимуме 600;Проценты в минимуме 50;Чтобы не начислялись проценты 5400;Погасить всё 39620;Для сохранения льготы 21500")
        assertEquals(540000L,x.amount(STOP))
        assertEquals(50000L,x.amount(AVAILABLE))
        val b=save(x)
        val d=b.debts.single()
        assertEquals(3950000L,b.remaining(d))
        assertEquals(3962000L,b.totalDebt)
        assertEquals(65000L,b.calendar(today,today.plusMonths(2),today).single().amount)
        assertEquals(0L,b.cash)
        assertTrue(b.entries.isEmpty())
    }
    @Test fun overLimit() {
        val b=save(parse("Альфа-Банк;На дату 01.01.2025;Лимит 80000;Основной долг 79900;Начисленные проценты 900;Вся задолженность 80800"))
        assertEquals(8080000L,b.totalDebt)
        val id=b.debts.single().id
        assertThrows(IllegalArgumentException::class.java) { b.post(Entry(Kind.EXPENSE,10001,"","2025-01-02",debtId=id)) }
    }
    @Test fun graceAndWithdrawal() {
        val x=parse("Альфа-Банк;На дату 01.01.2025;Лимит 50000;Основной долг 25000;Льгота покупки до 15.03.2025 10000;Льгота погашение другой карты до 15.03.2025 8000;Минимум не выставлен;Бесплатное снятие 5000;Комиссия за снятие 4% + 500")
        assertEquals(2,x.windows.size)
        assertEquals(0L,x.withdrawalFee(300000,500000))
        assertNull(x.withdrawalFee(600000,500000))
        assertNull(x[MINIMUM])
        val b=save(x)
        assertEquals(2,b.graceLines(b.debts.single(),today).size)
        assertNull(b.nextPayment(b.debts.single(),today))
    }
    @Test fun ozon() {
        val x=parse("Ozon Банк;Кредитная Ozon Карта;Номер договора OZ100000;На дату 01.01.2025;****1111 ****2222 ****3333;Лимит 80000;В льготе 10000;Вне льготы 40000;Начисленные проценты 500")
        assertEquals(3,x.masks.size)
        assertEquals(5000000L,x.principal)
        val terms=parse("Ozon Банк Индивидуальные условия;Номер договора OZ100000;1. Кредитный лимит 30000")
        val b=save(x).applyBank(listOf(Proposal(terms,"Я")),1).book
        assertEquals(8000000L,b.debts.single().limit)
        assertEquals(5050000L,b.totalDebt)
        assertEquals(3000000L,terms.amount(ORIGINAL_LIMIT))
        assertNull(b.plan(Strategy.AVALANCHE,today=today))
    }
    @Test fun formula() {
        val x=parse("Ozon Банк Индивидуальные условия;6. Обязательный платеж 4% от долга на конец периода не менее 400 рублей;Тело на конец периода 50000;Проценты к оплате 1200;Комиссии 100;Вся задолженность 51300")
        assertEquals(330000L,x.estimatedMinimum())
        assertEquals(10000L,x.copy(values=x.values+(TOTAL to "100")).estimatedMinimum())
        assertEquals(12300L,x.copy(values=x.values+(MINIMUM to "123")).estimatedMinimum())
    }
    @Test fun points() {
        val x=parse("Локо-Банк Автокредит;График;На дату 01.01.2025;Основной долг 2500;Ставка 0%;Дата платежа 30.01.2025;Ежемесячный платеж 1000;31.01.2025 1000;28.03.2025 500")
        val b=save(x)
        val list=b.forecast(b.debts.single(),today)
        assertEquals(listOf("2025-01-31","2025-02-28","2025-03-28"),list.map { it.date })
        assertEquals(50000L,list.last().payment)
    }
    @Test fun staleAndDifferentOwners() {
        val x=parse(offer)
        val p=Proposal(x,"Муж")
        val b=Book(members=listOf("Муж","Жена")).applyBank(listOf(p,p,p.copy(owner="Жена")),0).book
        assertEquals(2,b.debts.size)
        val stale=x.copy(values=x.values+mapOf(AS_OF to "2024-12-01",PRINCIPAL to "3"))
        assertEquals(b,b.applyBank(listOf(p.copy(data=stale)),1).book)
    }
    @Test fun cutoffAndPartialPayment() {
        val a=Account("Счёт",500000L)
        val first=save(parse(offer)).copy(accounts=listOf(a))
        val debt=first.debts.single()
        val entry=Entry(Kind.PAYMENT,30000,a.id,"2025-01-07",debtId=debt.id)
        val b=first.post(entry).post(entry.copy(id="older",date="2025-01-02"))
        val next=parse(offer.replace("01.01.2025","05.01.2025").replace("10 000","9400"))
        assertThrows(IllegalArgumentException::class.java) { b.applyBank(listOf(Proposal(next,"Я")),1) }
        val c=b.applyBank(listOf(Proposal(next,"Я",verified=true)),1).book
        assertEquals(910000L,c.remaining(debt))
        assertEquals(440000L,c.balance(a))
        assertEquals(70000L,c.nextPayment(debt,today.plusDays(10))!!.amount)
        assertEquals(910000L,c.cancel("older").remaining(debt))
        assertEquals(940000L,c.cancel(entry.id).remaining(debt))
        assertEquals(c,b.copy(bankHistory=c.bankHistory))
    }
    @Test fun rejectAmbiguityAndRollback() {
        val bad=read("$card;Лимит 23;Ставка 25,333%").single()
        assertTrue(bad.warnings.size>=2)
        val old=Book()
        assertThrows(IllegalArgumentException::class.java) {
            old.applyBank(listOf(Proposal(parse(offer),"Я"),Proposal(bad.data,"Я",warnings=bad.warnings)),0)
        }
        assertTrue(old.debts.isEmpty())
        assertTrue(parse(card.replace("39 620","39 621")).errors().isNotEmpty())
        assertEquals(12550L,parse("Альфа;Доступно 125,5О").amount(AVAILABLE))
        assertNull(bankDate("29.02.2025"))
        assertEquals("2024-02-29",bankDate("29.02.2024"))
    }
    @Test fun notifications() {
        for(bank in Bank.entries.dropLast(1)) {
            fun event(text:String,key:String="one")=SignalParser.read(bank,"test.app",key,100L,text)
            for(text in listOf("Код входа 123456 Покупка 100 руб","Отказ. Покупка 100 руб","Платеж будет 100 руб","OTP Покупка 100 руб"))
                assertNull(event(text))
            val purchase="Покупка 123,45 ₽"
            assertEquals(12345L,event(purchase)!!.amount)
            assertEquals(event(purchase),event(purchase))
            assertNotEquals(event(purchase),event(purchase,"two"))
        }
    }

    @Test fun fragmentsAndCanonicalAmounts() {
        val x=parse("СберКарта;На дату 01.01.2025;Вся задолженность 100;Сумма обязательного платежа 20")
        val y=parse("СберКарта;На дату 01.01.2025;Основной долг 90;Начисленные проценты 10")
        val b=Book().applyBank(listOf(x,y).map { Proposal(it,"Я",verified=true,group="one") },0).book
        val id=b.debts.single().id
        assertEquals(2,b.observations(id).size)
        assertEquals(2000L,b.snapshot(id)!!.data.amount(MINIMUM))
        assertEquals(9000L,b.snapshot(id)!!.data.principal)
        assertEquals(x.fingerprint,x.copy(values=x.values+(TOTAL to "100,00")).fingerprint)
        assertFalse(b.rateKnown(b.debts.single()))
        assertFalse(b.canForecast(b.debts.single()))
        val changed=y.copy(values=y.values+mapOf(PRINCIPAL to "91",INTEREST to "9"))
        assertThrows(IllegalArgumentException::class.java) { b.applyBank(listOf(Proposal(changed,"Я",link=id)),1) }
    }
    @Test fun bankLabelsAndReorderedColumns() {
        assertEquals(500L,parse("Альфа;Общая сумма задолженности 5").total)
        assertEquals(300L,parse("Ozon;Основная задолженность в льготном периоде 1;Основная задолженность вне льготного периода 2").principal)
        val x=parse("Локо-Банк График\nДата | Платеж | Проценты | Основной долг | Остаток\n01.03.2025 | 1 200 | 200 | 1 000 | 0")
        assertEquals(100000L,x.points.single().principal)
        assertEquals(20000L,x.points.single().interest)
    }
}
