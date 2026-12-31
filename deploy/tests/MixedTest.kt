package ru.balance.domain

import java.io.File
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MixedTest {
    @Test fun oldClient() {
        val dir=File(System.getenv("B2_FIXTURES"))
        val codec=Json { encodeDefaults=true }
        val compatible=codec.parseToJsonElement(File(dir,"compatible.json").readText()).jsonObject
        val old=codec.decodeFromJsonElement<Book>(compatible).checked()
        val edited=old.copy(incomePlan=1001L)
        val next=codec.encodeToJsonElement(edited.checked()).jsonObject
        assertEquals(compatible["imports"],next["imports"])
        assertEquals(compatible["debts"],next["debts"])
        File(dir,"returned.json").writeText(next.toString())
        assertThrows(kotlinx.serialization.SerializationException::class.java) {
            codec.decodeFromString<Book>(File(dir,"rules-v2.json").readText())
        }
    }
}
