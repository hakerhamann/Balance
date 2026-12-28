package ru.balance.storage

import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import ru.balance.domain.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class QueueTest {
    private class Memory : Journal() {
        var row: Snapshot? = null
        val outbox = mutableListOf<Pending>()
        override suspend fun latestBackup(prefix: String): Snapshot? = null
        override suspend fun remove(space: String) { row = null }
        override suspend fun clearQueue(space: String) { outbox.removeAll { it.space == space } }
        override suspend fun read(space: String) = row?.takeIf { it.space == space }
        override suspend fun write(row: Snapshot) { this.row = row }
        override suspend fun enqueue(item: Pending) { outbox.add(item) }
        override suspend fun chunk(id: String, start: Int) = byteArrayOf()
        override suspend fun head(space: String) = outbox.firstOrNull { it.space == space }
        override suspend fun ack(item: Pending) { outbox.remove(item) }
    }
    private val db = Memory()
    private val row = Snapshot("family", 1, byteArrayOf(1))
    private val item = Pending("op", "family", 0, byteArrayOf(2))

    @Test fun staleWriteIsRejected() = runBlocking {
        db.commit(row, item)
        assertTrue(runCatching { db.commit(row, item) }.exceptionOrNull() is IllegalStateException)
        assertEquals(listOf(item), db.outbox)
    }

    @Test fun lostReplyAndConflictKeepTheCommandUntilAcknowledged() = runBlocking {
        db.commit(row, item)
        var attempt = 0
        var pulls = 0
        val task = Synchronize(db, object : Replica {
            override fun invalidations(space: String) = emptyFlow<Unit>()
            override suspend fun pullAndMerge(space: String) { pulls++ }
            override suspend fun push(change: Pending): Receipt {
                assertEquals(item, change)
                return when (++attempt) {
                    1 -> throw IOException()
                    2 -> Receipt.CONFLICT
                    else -> Receipt.DUPLICATE
                }
            }
        })
        assertTrue(runCatching { task.flush("family") }.exceptionOrNull() is IOException)
        assertFalse(task.flush("family"))
        assertEquals(item, db.first("family"))
        assertEquals(0, pulls)
        assertTrue(task.flush("family"))
        assertEquals(1, pulls)
        assertNull(db.first("family"))
    }

    @Test fun twoOfflineImportsAndRevokedDevice() = runBlocking {
        val source=BankParser.parse(listOf(Page("Сбербанк Потребительский кредит;Номер договора TEST12345;На дату 01.02.2025;Основной долг 2350")),"household")
        val p=Proposal(source.single().data,"Жена")
        var remote=Book(members=listOf("Муж","Жена"))
        var version=0L
        var revoked=false
        fun enqueue() = remote.applyBank(listOf(p),version).book
        val first=enqueue()
        val second=enqueue()
        val other=Memory()
        suspend fun stage(queue: Memory,book: Book,id: String) {
            val payload=Json.encodeToString(book).toByteArray()
            queue.commit(Snapshot("family",1,payload),Pending(id,"family",0,payload))
        }
        stage(db,first,"one")
        stage(other,second,"two")
        val server=object:Replica {
            override fun invalidations(space: String)=emptyFlow<Unit>()
            override suspend fun pullAndMerge(space: String) {}
            override suspend fun push(change: Pending): Receipt {
                if (revoked) throw IOException()
                if (version!=change.base) return Receipt.CONFLICT
                remote=Json.decodeFromString<Book>(change.payload.decodeToString()).checked()
                version++
                return Receipt.ACCEPTED
            }
        }
        assertTrue(Synchronize(db,server).flush("family"))
        assertFalse(Synchronize(other,server).flush("family"))
        assertEquals(second,Json.decodeFromString<Book>(other.first("family")!!.payload.decodeToString()))
        assertEquals(1,remote.applyBank(listOf(p),version).skipped)
        revoked=true
        assertTrue(runCatching { Synchronize(other,server).flush("family") }.isFailure)
        assertEquals(235000L,remote.totalDebt)
        assertEquals(1,remote.debts.size)
    }
}
