package ru.balance.storage

import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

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
}
