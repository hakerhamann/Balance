package ru.balance.domain

import org.junit.Assert.*
import org.junit.Test

class FamilyTest {
    @Test fun wifeFirst() {
        val account = Account("Кошелёк",12123L)
        val entry = Entry(Kind.EXPENSE,111L,account.id,member="Владелец")
        val old = Book(accounts=listOf(account), entries=listOf(entry), members=listOf("Владелец","Участник"))
        val names = listOf("Жена","Муж")
        val next = old.familyNames(names)
        assertEquals(12012L,next.balance(account))
        assertEquals(entry.copy(member="Жена"),next.entries.single())
        assertEquals(next,next.familyNames(names))
        assertThrows(IllegalArgumentException::class.java) { next.familyNames(names.reversed()) }
        assertThrows(IllegalArgumentException::class.java) { Book().familyNames(names) }
    }
}
