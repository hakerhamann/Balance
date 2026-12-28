package ru.balance.domain

import org.junit.Assert.*
import org.junit.Test

class SingleProductTest {
    private val sources = listOf(
        Page("Справка;Потребительский кредит;Номер договора TEST0001;Сумма кредита 20000"),
        Page("Потребительский кредит;На дату 10.02.2025;Основной долг 12500,50",2,true),
        Page("Ставка 35,10 %;ПСК 35,123 %",3)
    )

    @Test fun allSevenCombinations() {
        for (mask in 1..7) {
            val pages=sources.filterIndexed { i,_ -> mask and (1 shl i)!=0 }
            val result=BankParser.single(Bank.SBER,pages,"test").data
            assertEquals(Bank.SBER,result.bank)
            if (mask and 1 != 0) assertEquals(2000000L,result.amount(Field.INITIAL))
            if (mask and 2 != 0) assertEquals(1250050L,result.principal)
            if (mask and 4 != 0) assertEquals(3510L,result.amount(Field.RATE))
        }
    }

    @Test fun oneDebtAndOneSnapshotOnRepeat() {
        val c=BankParser.single(Bank.SBER,sources,"test")
        val b=Book()
        val p=Proposal(c.data,b.members.first(),verified=true)
        val applied=b.applyBank(listOf(p),0)
        assertEquals(1,applied.created)
        assertEquals(1250050L,applied.book.totalDebt)
        val repeated=applied.book.applyBank(listOf(p),1)
        assertEquals(1,repeated.skipped)
        assertEquals(applied.book,repeated.book)
        assertEquals(0L,b.totalDebt)
    }

    @Test fun differentAgreementsNeverCombined() {
        assertThrows(ImportConflict::class.java) {
            BankParser.single(Bank.SBER,sources+Page("Номер договора TEST0002"),"test")
        }
    }

    @Test fun differentBalancesRequireReview() {
        val c=BankParser.single(Bank.SBER,sources+Page("Основной долг 10000"),"test")
        assertTrue(c.warnings.any { it.startsWith("Разные значения") })
        val b=Book()
        assertThrows(ImportConflict::class.java) {
            b.applyBank(listOf(Proposal(c.data,b.members.first(),warnings=c.warnings)),0)
        }
    }
}
