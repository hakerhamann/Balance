package ru.balance.storage

import android.content.Context
import android.util.AtomicFile
import androidx.room.withTransaction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*
import kotlinx.serialization.*
import kotlinx.serialization.json.*
import ru.balance.domain.Book
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID

@Serializable
private data class Binding(val url: String, val session: Session, val family: String? = null, val slot: Int = 1) {
    val space get() = "cloud:$url:${session.userId}:$family"
}

class Cloud(private val context: Context, private val local: Local, private val url: String, private val key: String) {
    private val lock = Mutex()
    private val db = local.db
    private val journal = db.journal()
    private val vault = local.vault
    private val codec = Json { encodeDefaults = true }
    private val file = AtomicFile(File(context.noBackupFilesDir, "family.session"))
    private var binding: Binding? = null
    private var api: Supabase? = null
    private val updates = MutableStateFlow<Document?>(null)
    val document = updates.asStateFlow()
    private val status = MutableStateFlow("Подключение…")
    val message = status.asStateFlow()
    private val active = MutableStateFlow(false)
    val signedIn = active.asStateFlow()
    private val conflict = MutableStateFlow(false)
    val conflicting = conflict.asStateFlow()
    val slot get() = binding?.slot ?: 1
    private val account get() = checkNotNull(binding)
    private val server get() = checkNotNull(api)

    private fun persist(value: Binding) {
        val bytes = vault.seal(codec.encodeToString(value).toByteArray(), "session-v1")
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
        binding = value
        active.value = true
    }

    private suspend fun restore() {
        if (url.isBlank() || binding != null || !file.baseFile.exists()) return
        val b = codec.decodeFromString<Binding>(vault.unseal(file.readFully(), "session-v1").decodeToString())
        if (b.url != url) return
        api = Supabase(url, key)
        binding = b
        active.value = true
    }

    suspend fun resume() = withContext(Dispatchers.IO) {
        lock.withLock {
            restore()
            if (binding != null) enter()
        }
    }

    private suspend fun token(): String {
        if (account.session.expiresAt < Instant.now().epochSecond + 90) {
            val fresh = server.refresh(account.session.refreshToken)
            check(fresh.userId == account.session.userId)
            persist(account.copy(session = fresh))
        }
        return account.session.accessToken
    }

    suspend fun authenticate(email: String, password: String, mode: String) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                check(binding == null)
                require(!key.startsWith("sb_secret_"))
                val client = Supabase(url, key)
                val session = when (mode) {
                    "Регистрация" -> client.register(email, password)
                    "Вход" -> client.login(email, password)
                    else -> { client.recover(email); null }
                }
                if (session == null) return@withLock "Проверьте почту и перейдите по ссылке из письма."
                api = client
                persist(Binding(url, session))
                enter()
                ""
            }
        }

    private suspend fun rpc(name: String, args: JsonObjectBuilder.() -> Unit = {}) =
        server.rpc(token(), name, buildJsonObject(args))

    suspend fun connect(value: String, join: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            check(account.family == null)
            val id = if (join) rpc("join_family") { put("code", value) }
                else rpc("create_family") { put("label", value) }
            persist(account.copy(family = id.jsonPrimitive.content))
            enter()
        }
    }

    suspend fun invite() = withContext(Dispatchers.IO) {
        lock.withLock { rpc("invite_partner") { put("f", account.family) }.jsonPrimitive.content }
    }

    private fun decode(space: String, revision: Long, bytes: ByteArray): Book =
        codec.decodeFromString(vault.unseal(bytes, "$space:$revision").decodeToString())

    private fun snapshot(doc: Document) = Snapshot(doc.space, doc.revision,
        vault.seal(codec.encodeToString(doc.book).toByteArray(), "${doc.space}:${doc.revision}"))

    private suspend fun enter() {
        if (account.family == null) {
            val id = rpc("current_family").jsonPrimitive.contentOrNull ?: return
            persist(account.copy(family = id))
        }
        val cached = journal.read(account.space)
        if (cached == null) pull()
        else updates.value = Document(cached.space, cached.revision, decode(cached.space, cached.revision, cached.payload))
        status.value = "Проверка обновлений…"
        SyncWorker.schedule(context, account.space)
    }

    private suspend fun pull() {
        val data = rpc("read_book") { put("f", account.family) }.jsonObject
        val seat = data.getValue("slot").jsonPrimitive.int
        if (seat != account.slot) persist(account.copy(slot = seat))
        val version = data.getValue("version").jsonPrimitive.long
        val raw = data.getValue("book")
        val book = if (raw is JsonNull) Book(members = listOf("Владелец", "Участник"))
            else codec.decodeFromJsonElement<Book>(raw)
        if (book.categories.isEmpty() || book.members.size != 2) throw IOException("Формат книги не поддерживается")
        val doc = Document(account.space, version, book)
        db.withTransaction {
            check(journal.first(doc.space) == null)
            journal.write(snapshot(doc))
        }
        updates.value = doc
    }

    suspend fun save(previous: Document, next: Book) = withContext(Dispatchers.IO) {
        lock.withLock {
            check(previous == updates.value && previous.space == account.space && !conflict.value)
            val doc = previous.copy(revision = previous.revision + 1, book = next)
            val row = snapshot(doc)
            journal.commit(row, Pending(UUID.randomUUID().toString(), row.space, previous.revision, row.payload))
            updates.value = doc
            status.value = "В очереди на отправку"
            SyncWorker.schedule(context, doc.space)
        }
    }

    private val replica = object : Replica {
        override fun invalidations(space: String): Flow<Unit> = flow {
            val changes = lock.withLock {
                check(account.space == space)
                server.changes(token(), checkNotNull(account.family))
            }
            emitAll(changes)
        }
        override suspend fun push(change: Pending): Receipt {
            val book = decode(change.space, change.base + 1, change.payload)
            return try {
                val result = rpc("save_book") {
                    put("f", account.family)
                    put("op", change.operation)
                    put("expected", change.base)
                    put("book", codec.encodeToJsonElement(book))
                }
                check(result.jsonPrimitive.long == change.base + 1)
                Receipt.ACCEPTED
            } catch (e: SupabaseException) {
                if (e.code == "40001") Receipt.CONFLICT else throw e
            }
        }
        override suspend fun pullAndMerge(space: String) = pull()
    }

    suspend fun flush(space: String): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            restore()
            if (binding?.space != space) return@withLock true
            try {
                val ok = Synchronize(journal, replica).flush(space)
                conflict.value = !ok
                status.value = if (ok) "Синхронизировано" else "Конфликт · откройте «Мы вместе»"
                ok
            } catch (e: IOException) {
                status.value = if (e is SupabaseException) "Ошибка доступа к серверу" else "Нет связи · повторим позже"
                throw e
            }
        }
    }

    suspend fun listen(space: String) = withContext(Dispatchers.IO) {
        while (isActive) {
            try {
                flush(space)
                withTimeoutOrNull(240_000) {
                    replica.invalidations(space).collect { flush(space) }
                }
            } catch (e: IOException) {
                status.value = "Нет связи · повторим позже"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status.value = "Проверьте версию приложения и данные"
            }
            delay(5000)
        }
    }

    // Сохраняем обе версии при явном разрешении конфликта.
    suspend fun archiveConflict() = withContext(Dispatchers.IO) {
        lock.withLock {
            check(conflict.value)
            val doc = checkNotNull(updates.value)
            val backup = doc.copy(space = doc.space + ":backup:" + System.currentTimeMillis())
            db.withTransaction {
                journal.write(snapshot(backup))
                journal.clearQueue(doc.space)
                journal.remove(doc.space)
            }
            conflict.value = false
            updates.value = null
            enter()
        }
    }

    suspend fun backup(): Book? = withContext(Dispatchers.IO) {
        lock.withLock { journal.latestBackup(account.space + ":backup:")?.let { decode(it.space, it.revision, it.payload) } }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        lock.withLock {
            check(journal.first(account.space) == null)
            try { server.logout(token()) } catch (_: IOException) { /* локальный выход доступен без сети */ }
            journal.remove(account.space)
            file.delete()
            binding = null
            api = null
            active.value = false
            updates.value = null
            conflict.value = false
        }
    }
}
