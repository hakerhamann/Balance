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
private data class Binding(val url: String, val session: Session, val family: String? = null, val slot: Int = 1, val synced: Long = 0, val role: String = "") {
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
    private val queued = MutableStateFlow(0)
    val pending = queued.asStateFlow()
    private val last = MutableStateFlow(0L)
    val lastSync = last.asStateFlow()
    private val other = MutableStateFlow<Document?>(null)
    val alternative = other.asStateFlow()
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
            val fresh = try {
                if (account.role.isEmpty()) server.refresh(account.session.refreshToken)
                else server.device(account.role, deviceToken())
            } catch (_: PairingRequired) { throw SupabaseException(403,"42501") }
            catch (e: SupabaseException) {
                if (e.status in listOf(400,401)) throw SupabaseException(401, "session_expired")
                throw e
            }
            check(fresh.userId == account.session.userId)
            persist(account.copy(session = fresh))
        }
        return account.session.accessToken
    }

    private fun deviceToken(): String {
        val storage = AtomicFile(File(context.noBackupFilesDir, "device.key"))
        val aad = "balance-device-v1:$url"
        if (storage.baseFile.exists()) return vault.unseal(storage.readFully(), aad).decodeToString()
        val token = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        val output = storage.startWrite()
        try {
            output.write(vault.seal(token.toByteArray(), aad))
            storage.finishWrite(output)
        } catch (e: Exception) {
            storage.failWrite(output)
            throw e
        }
        return token
    }

    suspend fun signInDevice(role: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            check(binding == null)
            require(role in listOf("husband","wife"))
            val client = Supabase(url,key)
            val session = client.device(role,deviceToken())
            api = client
            persist(Binding(url,session,role=role))
            enter()
        }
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

    private suspend fun cached(space: String): Document? =
        db.unpack(space, vault)?.let { (revision, bytes) ->
            Document(space, revision, codec.decodeFromString<Book>(bytes.decodeToString()))
        }

    private suspend fun store(doc: Document) {
        db.replacePages(vault.pack(doc.space, doc.revision, codec.encodeToString(doc.book).toByteArray()))
    }

    private suspend fun enter() {
        if (account.family == null) {
            val id = try { rpc("current_family").jsonPrimitive.contentOrNull }
            catch (e: SupabaseException) {
                if (e.status == 403 || e.status == 401) {
                    disconnect(if (e.status == 403) "Телефон отвязан" else "Нужен вход")
                    return
                }
                throw e
            } ?: run {
                status.value = "Создайте семью или примите приглашение"
                return
            }
            persist(account.copy(family = id))
        }
        val space = account.space
        val doc = cached(space)
        queued.value = db.pages().pending(space)
        other.value = cached("$space:conflict")
        conflict.value = other.value != null
        last.value = account.synced
        if (doc != null) updates.value = doc
        status.value = if (conflict.value) "Есть конфликт" else "Проверка обновлений…"
        SyncWorker.schedule(context, space)
        if (doc == null) syncLocked(space)
    }

    private suspend fun remote(): Document {
        val data = rpc("read_book") { put("f", account.family) }.jsonObject
        val seat = data.getValue("slot").jsonPrimitive.int
        if (seat != account.slot) persist(account.copy(slot = seat))
        val version = data.getValue("version").jsonPrimitive.long
        val raw = data.getValue("book")
        val book = if (raw is JsonNull) Book(members = listOf("Владелец", "Участник"))
            else codec.decodeFromJsonElement<Book>(raw)
        require(book.categories.isNotEmpty() && book.members.size == 2)
        return Document(account.space, version, book.checked())
    }

    private suspend fun pull() {
        val doc = remote()
        db.withTransaction {
            check(db.pages().pending(doc.space) == 0)
            store(doc)
        }
        updates.value = doc
    }

    private suspend fun commit(previous: Document, next: Book): Document {
        val doc = previous.copy(revision = previous.revision + 1, book = next.checked())
        val bytes = codec.encodeToString(doc.book).toByteArray()
        checkFamilySize(bytes.size)
        val rows = vault.pack(doc.space, doc.revision, bytes)
        val payload = vault.seal(bytes, "${doc.space}:${doc.revision}")
        db.withTransaction {
            if (db.pages().pending(doc.space) >= 100) throw FamilyLimit("В очереди 100 изменений. Дождитесь отправки. Новое изменение не сохранено.")
            db.replacePages(rows, previous.revision)
            journal.enqueue(Pending(UUID.randomUUID().toString(), doc.space, previous.revision, payload))
        }
        return doc
    }

    suspend fun save(previous: Document, next: Book) = withContext(Dispatchers.IO) {
        lock.withLock {
            check(previous == updates.value && previous.space == account.space && !conflict.value)
            val doc = commit(previous, next)
            updates.value = doc
            queued.value = db.pages().pending(doc.space)
            status.value = "Ожидают отправки · ${queued.value}"
            SyncWorker.schedule(context, doc.space)
        }
    }

    suspend fun revoke() = withContext(Dispatchers.IO) {
        lock.withLock {
            check(account.slot == 1 && account.family != null)
            rpc("revoke_partner") { put("f", account.family) }
            Unit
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
            checkFamilySize(change.payload.size - 28)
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

    private suspend fun syncLocked(space: String): Boolean {
        try {
            val ok = Synchronize(journal, replica).flush(space)
            if (!ok) {
                val copy = remote().copy(space = "$space:conflict")
                store(copy)
                other.value = copy
                conflict.value = true
                status.value = "Есть конфликт"
            } else {
                val now = System.currentTimeMillis()
                persist(account.copy(synced = now))
                last.value = now
                status.value = "Синхронизировано"
            }
            return ok
        } catch (e: SupabaseException) {
            when {
                e.status == 401 || e.code == "session_expired" -> disconnect("Нужен вход")
                e.code == "42501" || e.status == 403 -> disconnect("Доступ отозван")
                e.status >= 500 || e.status == 429 -> {
                    status.value = "Сервер временно недоступен"
                    throw e
                }
                else -> status.value = "Сервер отклонил запрос"
            }
            return false
        } catch (e: IOException) {
            status.value = "Нет сети"
            throw e
        } catch (e: FamilyLimit) {
            status.value = e.message.orEmpty()
            return false
        } finally {
            if (binding?.space == space) queued.value = db.pages().pending(space)
        }
    }

    suspend fun flush(space: String): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            restore()
            if (binding?.family == null || binding?.space != space) return@withLock true
            syncLocked(space)
        }
    }

    suspend fun listen(space: String) = withContext(Dispatchers.IO) {
        while (isActive && updates.value?.space == space) {
            try {
                flush(space)
                if (updates.value?.space != space) break
                withTimeoutOrNull(60_000) {
                    replica.invalidations(space).collect { flush(space) }
                }
            } catch (_: IOException) {
                if (updates.value?.space == space && status.value == "Синхронизировано")
                    status.value = "Нет сети"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (updates.value?.space == space) status.value = "Проверьте версию приложения и данные"
            }
            delay(5000)
        }
    }

    // Подтверждение относится к конкретной показанной паре, включая версию сервера.
    suspend fun resolve(shown: Document, keepLocal: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            val localDoc = checkNotNull(updates.value)
            check(conflict.value && other.value == shown && localDoc.space == account.space)
            val fresh = remote()
            if (fresh.copy(space = shown.space) != shown) {
                val replacement = fresh.copy(space = shown.space)
                store(replacement)
                other.value = replacement
                error("Версия изменилась")
            }
            val space = fresh.space
            val result = db.withTransaction {
                val archive = if (keepLocal) fresh else localDoc
                store(archive.copy(space = "$space:backup:${System.currentTimeMillis()}"))
                journal.clearQueue(space)
                store(fresh)
                db.pages().clear("pages|${shown.space}|")
                journal.remove(shown.space)
                if (keepLocal) commit(fresh, localDoc.book) else fresh
            }
            other.value = null
            conflict.value = false
            updates.value = result
            queued.value = db.pages().pending(space)
            status.value = if (keepLocal) "Ожидают отправки · 1" else "Проверка обновлений…"
            SyncWorker.schedule(context, space)
        }
    }

    suspend fun backup(): Book? = withContext(Dispatchers.IO) {
        lock.withLock {
            check(updates.value?.space == account.space)
            db.pages().newest(account.space + ":backup:")?.let { cached(it)?.book }
        }
    }

    private fun disconnect(reason: String) {
        file.delete()
        binding = null
        api = null
        updates.value = null
        other.value = null
        conflict.value = false
        queued.value = 0
        last.value = 0
        status.value = reason
        active.value = false
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        lock.withLock {
            try { server.logout(token()) } catch (_: IOException) { /* локальный выход без сети */ }
            disconnect("Нужен вход")
        }
    }
}

class FamilyLimit(message: String) : IllegalArgumentException(message)

internal fun checkFamilySize(bytes: Int) {
    if (bytes > 768 * 1024) throw FamilyLimit(
        "Семейная книга превышает 768 КиБ. Новое изменение не сохранено. Предыдущие записи сохранены."
    )
}
