package ru.balance.storage

import androidx.room.withTransaction
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import ru.balance.domain.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PagesTest {
    @Test fun legacyInterruptedSaveAndRestart() = runBlocking {
        val vault = Vault { KeyGenerator.getInstance("AES").generateKey() }
        val context = RuntimeEnvironment.getApplication()
        val wallet = Account("Тест")
        val book = Book(listOf(wallet), entries = List(12000) {
            Entry(Kind.EXPENSE,1,wallet.id,"2026-01-02",id=it.toString())
        })
        val legacy = Json { encodeDefaults = true }.encodeToString(book).substringBefore(",\"customOrder\"") + "}"
        check(legacy.toByteArray().size > 2097152)
        val local = Local(context,vault)
        val db = local.db
        db.journal().write(Snapshot("personal",1,vault.seal(legacy.toByteArray(),"personal:1")))
        val initial = local.open("personal")
        assertEquals(book,initial.book)
        val aborted = runCatching {
            db.withTransaction {
                db.replacePages(vault.pack("personal",2,legacy.toByteArray()),1)
                error("Прерывание")
            }
        }
        assertEquals("Прерывание",aborted.exceptionOrNull()?.message)
        local.close()
        val restart = Local(context,vault)
        try {
            assertEquals(initial,restart.open("personal"))
            val saved = restart.save(initial,book.cancel("0"))
            assertTrue(runCatching { restart.save(initial,book) }.isFailure)
            assertEquals(saved,restart.open("personal"))
            val dao = restart.db.journal()
            val first = checkNotNull(dao.read("pages|personal|0"))
            val second = checkNotNull(dao.read("pages|personal|1"))
            dao.write(first.copy(payload=second.payload))
            assertTrue(runCatching { restart.open("personal") }.isFailure)
            dao.remove(first.space)
            assertTrue(runCatching { restart.open("personal") }.isFailure)
            dao.write(first)
            assertEquals(saved,restart.open("personal"))
        } finally { restart.close() }
    }
}
