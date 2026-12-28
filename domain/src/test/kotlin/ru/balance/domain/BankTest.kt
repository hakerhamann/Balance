package ru.balance.domain

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import ru.balance.domain.Field.*

class BankTest {
    private val today=LocalDate.parse("2025-01-01")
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

}
