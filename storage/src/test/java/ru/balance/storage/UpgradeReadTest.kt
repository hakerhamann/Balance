package ru.balance.storage

import java.io.File
import androidx.room.withTransaction
import java.time.LocalDate
import javax.crypto.spec.SecretKeySpec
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
@Config(sdk=[34])
class UpgradeReadTest {
    @Test fun existingDatabaseWithoutSourceFiles() = runBlocking {
        val ctx=RuntimeEnvironment.getApplication()
        val dir=File("build/previous")
        if(!dir.exists() && System.getenv("BALANCE_REQUIRE_151")!="1")
            org.junit.Assume.assumeTrue("Запустите deploy/test_upgrade.sh",false)
        check(File(dir,"version").readText().trim()=="15ed3a7")
        println("Чтение Room из v1.5.1 (15ed3a7)")
        val destination=ctx.getDatabasePath("balance.db")
        destination.parentFile!!.mkdirs()
        File(dir,"old.db").copyTo(destination,overwrite=false)
        val vault=Vault { SecretKeySpec(ByteArray(32) { it.toByte() },"AES") }
        val expected=File(dir,"expected.sha256").readBytes()
        val backup=File(dir,"old.bala").inputStream().use { Backup.decrypt("demo","synthetic-test-only".toCharArray(),it) }
        val codec=Json { encodeDefaults=true }
        repeat(2) {
            val local=Local(ctx,vault)
            try {
                val space="cloud:synthetic"
                val (revision,bytes)=local.db.unpack(space,vault)!!
                assertEquals(1L,revision)
                val queued=local.db.journal().first(space)!!
                assertEquals(0L,queued.base)
                assertEquals("test",queued.operation)
                assertArrayEquals(bytes,vault.unseal(queued.payload,"$space:1"))
                val book=codec.decodeFromString<Book>(bytes.decodeToString()).checked()
                assertEquals(8,book.debts.size)
                assertEquals(7,book.imports.size)
                assertEquals(70000L,book.liability(book.debts.single { it.id=="manual" }))
                assertTrue(book.entries.single { it.id=="cancel" }.cancelled)
                assertEquals(book,backup)
                assertEquals(book,codec.decodeFamilyBook(codec.encodeFamilyBook(book)))
                val day=LocalDate.of(2025,2,3)
                val plan=book.advise(200000,day,day)
                assertEquals(plan.budget,plan.reserve+plan.shares.sumOf { it.quote.applied+it.quote.fee })
                val actual=java.security.MessageDigest.getInstance("SHA-256").digest(codec.encodeToString(book).toByteArray())
                assertArrayEquals(expected,actual)
                assertEquals(1,local.db.pages().pending(space))
                val failure=runCatching {
                    local.db.withTransaction {
                        local.db.journal().clearQueue(space)
                        local.db.journal().remove(space)
                        throw android.database.sqlite.SQLiteFullException()
                    }
                }.exceptionOrNull()
                assertTrue(failure is android.database.sqlite.SQLiteFullException)
                assertEquals(1,local.db.pages().pending(space))
                assertArrayEquals(bytes,local.db.unpack(space,vault)!!.second)
            } finally { local.close() }
        }
    }
}
