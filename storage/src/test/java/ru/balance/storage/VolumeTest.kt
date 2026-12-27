package ru.balance.storage

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import ru.balance.domain.*
import java.time.*
import java.io.ByteArrayOutputStream
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ru-rRU")
class VolumeTest {
    @Test fun journalPath() = runBlocking {
        val local = Local(RuntimeEnvironment.getApplication(), Vault { KeyGenerator.getInstance("AES").generateKey() })
        try {
            var doc = local.open("personal")
            val month = YearMonth.of(2026, 12)
            val key = java.util.UUID.randomUUID().toString().toCharArray()
            for (size in listOf(1000, 10000, 50000)) {
                val rows = List(size) { Entry(Kind.EXPENSE, 100, "w",
                    month.atEndOfMonth().minusDays(it % 1826L).toString(), id = it.toString()) }
                val book = Book(listOf(Account("Тест", 100000000, id="w")),
                    List(20) { Debt("Тест",100000,100000,1200,10000,"2026-12-31",id="d$it") }, rows)
                val family = book.copy(members = listOf("А","Б"))
                val bytes = kotlinx.serialization.json.Json { encodeDefaults = true }
                    .encodeToString(Book.serializer(),family).toByteArray()
                check(runCatching { checkFamilySize(bytes.size) }.isSuccess == (size == 1000))
                val space = "cloud:test:$size"
                local.db.replacePages(local.vault.pack(space,1,bytes))
                check(local.db.unpack(space,local.vault)!!.second.contentEquals(bytes))
                val journal = local.db.journal()
                journal.enqueue(Pending("op$size",space,0,local.vault.seal(bytes,"$space:1")))
                val item = checkNotNull(journal.first(space))
                check(local.vault.unseal(item.payload,"$space:1").contentEquals(bytes))
                journal.ack(item)
                check(local.db.pages().pending(space) == 0)
                println("family $size bytes=${bytes.size}")
                val data = ByteArrayOutputStream()
                val out = mutableListOf<Long>()
                suspend fun measure(task: suspend () -> Unit) {
                    val start = System.nanoTime()
                    task()
                    out.add((System.nanoTime() - start) / 1000)
                }
                measure { doc = local.save(doc, book) }
                measure { check(local.open("personal").book == book) }
                measure { check(book.active.filter { it.date.startsWith("2026-12") }.isNotEmpty()) }
                measure { check(book.revise(rows[0], rows[0].copy(amount=300)).revisions.size == 1) }
                measure { check(book.cancel("0").active.size == size - 1) }
                measure { check(book.balanceSeries(month, month.atEndOfMonth()).last() == book.overview(month).balance) }
                measure { Backup.encrypt("personal", book, key, data) }
                measure {
                    val restored = Backup.decrypt("personal", key, data.toByteArray().inputStream())
                    doc = local.restore(doc, restored)
                    check(local.open("personal").book == book && local.previousBook("personal") == book)
                }
                val rt = Runtime.getRuntime()
                println("volume $size $out bytes=${data.size()} used=${rt.totalMemory()-rt.freeMemory()}")
            }
        } finally { local.close() }
    }
}
