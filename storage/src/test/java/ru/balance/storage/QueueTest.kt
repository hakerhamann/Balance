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
        val input=java.io.File("../examples/import/consumer-loan.json").readBytes()
        var remote=Book(members=listOf("Муж","Жена"))
        var version=0L
        var revoked=false
        fun enqueue() = BalanceImport.read(input,remote).preview(version).result.book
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
        assertEquals(1,BalanceImport.read(input,remote).preview(version).result.skipped)
        revoked=true
        assertTrue(runCatching { Synchronize(other,server).flush("family") }.isFailure)
        assertEquals(63000000L,remote.totalDebt)
        assertEquals(1,remote.debts.size)
    }

    /** Обмен двух изолированных очередей. Файлы между фазами создаёт test_pair_21.py. */
    @Test fun rollingUpgrade() = runBlocking {
        val codec=Json { encodeDefaults=true }
        val dir=System.getenv("BALANCE_PAIR_DIR")?.let { java.io.File(it) }
        val phase=System.getenv("BALANCE_PAIR_STEP")?.toInt() ?: 0
        fun encode(book: Book)=codec.encodeFamilyBook(book).toString().toByteArray()
        fun decode(bytes: ByteArray)=codec.decodeFamilyBook(codec.parseToJsonElement(bytes.decodeToString())).checked()
        val account=Account("Тест",100000,id="pair")
        val initial=Book(accounts=listOf(account),members=listOf("Муж","Жена"))
        val before=if(phase==0) initial else decode(java.io.File(dir,"remote").readBytes())
        check(before.entries.size==2*phase)
        val left=Memory()
        val right=Memory()
        val space="cloud:synthetic"
        fun edit(index:Int)=Entry(Kind.EXPENSE,1L,account.id,"2026-01-03",
            member=initial.members[index],id="step-$phase-$index")
        val base=2L*phase
        suspend fun stage(queue: Memory,book: Book,rev:Long,op:String) {
            val payload=encode(book)
            if(rev>0) queue.write(Snapshot(space,rev,encode(before)))
            queue.commit(Snapshot(space,rev+1,payload),Pending(op,space,rev,payload))
        }
        stage(left,before.post(edit(0)),base,"a-$phase")
        val other=if(phase==1 && dir!=null) decode(java.io.File(dir,"offline").readBytes()) else before.post(edit(1))
        assertEquals(before.post(edit(1)),other)
        stage(right,other,base,"b-$phase")
        val receipts=mutableSetOf<String>()
        var server=before
        var revision=base
        val replica=object:Replica {
            override fun invalidations(space:String)=emptyFlow<Unit>()
            override suspend fun pullAndMerge(space:String) {}
            override suspend fun push(change:Pending):Receipt {
                if(change.operation in receipts) return Receipt.DUPLICATE
                if(revision!=change.base) return Receipt.CONFLICT
                server=decode(change.payload)
                receipts+=change.operation
                revision++
                if(receipts.size==1) throw IOException()
                return Receipt.ACCEPTED
            }
        }
        assertTrue(runCatching { Synchronize(left,replica).flush(space) }.exceptionOrNull() is IOException)
        assertTrue(Synchronize(left,replica).flush(space))
        assertFalse(Synchronize(right,replica).flush(space))
        assertEquals(other,decode(right.first(space)!!.payload))
        assertEquals(before.post(edit(0)),server)
        // Явный выбор обеих операций после просмотра двух версий.
        val resolved=server.post(other.entries.last())
        right.clearQueue(space)
        stage(right,resolved,revision,"merge-$phase")
        assertTrue(Synchronize(right,replica).flush(space))
        assertTrue(Synchronize(right,replica).flush(space))
        assertEquals(base+2,revision)
        assertEquals(100000L-revision,server.cash)
        assertEquals(resolved,server)
        if(dir!=null) {
            java.io.File(dir,"remote").writeBytes(encode(server))
            if(phase==0) java.io.File(dir,"offline").writeBytes(encode(server.post(edit(1).copy(id="step-1-1"))))
        }
        println("Фаза обмена $phase пройдена")
    }
}
