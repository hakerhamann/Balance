package ru.balance.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.balance.domain.*

@Entity
data class Snapshot(@PrimaryKey val space: String, val revision: Long, val payload: ByteArray)

@Entity
data class Pending(@PrimaryKey val operation: String, val space: String, val base: Long, val payload: ByteArray)

@Dao
abstract class Journal {
    @Query("SELECT * FROM Snapshot WHERE space=:space")
    abstract suspend fun read(space: String): Snapshot?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun write(row: Snapshot)
    @Insert
    abstract suspend fun enqueue(item: Pending)
    @Query("SELECT operation,space,base,substr(payload,1,262144) AS payload FROM Pending WHERE space=:space ORDER BY base LIMIT 1")
    internal abstract suspend fun head(space: String): Pending?

    @Query("SELECT substr(payload,:start,262144) FROM Pending WHERE operation=:id")
    internal abstract suspend fun chunk(id: String, start: Int): ByteArray

    @Transaction
    open suspend fun first(space: String): Pending? {
        val item = head(space) ?: return null
        if (item.payload.size < 262144) return item
        val out = java.io.ByteArrayOutputStream()
        var bytes = item.payload
        while (bytes.isNotEmpty()) {
            out.write(bytes)
            bytes = chunk(item.operation, out.size() + 1)
        }
        return item.copy(payload = out.toByteArray())
    }
    @Delete
    abstract suspend fun ack(item: Pending)

    @Query("SELECT * FROM Snapshot WHERE substr(space,1,length(:prefix))=:prefix ORDER BY space DESC LIMIT 1")
    abstract suspend fun latestBackup(prefix: String): Snapshot?
    @Query("DELETE FROM Snapshot WHERE space=:space")
    abstract suspend fun remove(space: String)
    @Query("DELETE FROM Pending WHERE space=:space")
    abstract suspend fun clearQueue(space: String)

    @Transaction
    open suspend fun commit(row: Snapshot, change: Pending?) {
        check((read(row.space)?.revision ?: 0L) + 1 == row.revision)
        if (change != null) {
            require(change.space == row.space && change.base == row.revision - 1)
            enqueue(change)
        }
        write(row)
    }
}

@Database(entities = [Snapshot::class, Pending::class], version = 1)
abstract class LocalDb : RoomDatabase() {
    abstract fun journal(): Journal
    internal abstract fun pages(): Pages
}

private val Context.settings by preferencesDataStore("settings")
data class Document(val space: String, val revision: Long, val book: Book)
interface BookRepository {
    suspend fun open(space: String): Document
    suspend fun save(previous: Document, next: Book): Document
}

internal class Vault(private val loadKey: () -> SecretKey = {
        val alias = "balance-v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
            generateKey()
        }
}) {
    private val key by lazy(loadKey)

    fun seal(bytes: ByteArray, context: String) = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, key)
        updateAAD(context.toByteArray())
        iv + doFinal(bytes)
    }

    fun unseal(bytes: ByteArray, context: String) = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        updateAAD(context.toByteArray())
        doFinal(bytes, 12, bytes.size - 12)
    }
}

interface ForecastReserve {
    fun readReserve(key:String):Long
    fun writeReserve(key:String, amount:Long)
}

class Local internal constructor(private val context: Context, internal val vault: Vault) : BookRepository, ForecastReserve {
    private val reserves get() = context.getSharedPreferences("forecast-reserves",0)
    override fun readReserve(key:String):Long {
        val raw=reserves.getString(key,null) ?: return 0L
        val bytes=android.util.Base64.decode(raw,android.util.Base64.NO_WRAP)
        return java.nio.ByteBuffer.wrap(vault.unseal(bytes,"reserve:$key")).long.also { require(it>=0) }
    }
    override fun writeReserve(key:String,amount:Long) {
        require(amount>=0)
        val bytes=vault.seal(java.nio.ByteBuffer.allocate(8).putLong(amount).array(),"reserve:$key")
        check(reserves.edit().putString(key,android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP)).commit())
    }
    constructor(context: Context) : this(context, Vault())
    val signals = Signals(context,vault)
    internal val db = Room.databaseBuilder(context, LocalDb::class.java, "balance.db").build()
    private val json = Json { encodeDefaults = true }
    private val lockKey = booleanPreferencesKey("requireAuthentication")
    val lockEnabled = context.settings.data.map { it[lockKey] ?: false }
    suspend fun setLockEnabled(value: Boolean) { context.settings.edit { it[lockKey] = value } }

    private val themeKey = stringPreferencesKey("theme")
    val theme = context.settings.data.map { it[themeKey] ?: "Системная" }
    suspend fun setTheme(value: String) { context.settings.edit { it[themeKey] = value } }

    override suspend fun open(space: String): Document = withContext(Dispatchers.IO) {
        require(space in listOf("demo", "personal"))
        val row = db.unpack(space, vault)
        if (row == null) save(Document(space, 0, Book()), if (space == "demo") demo() else Book())
        else Document(space, row.first, json.decodeFromString<Book>(row.second.decodeToString()).checked())
    }

    override suspend fun save(previous: Document, next: Book): Document = withContext(Dispatchers.IO) {
        val updated = previous.copy(revision = previous.revision + 1, book = next)
        require(previous.space in listOf("personal", "demo"))
        val data = vault.pack(updated.space, updated.revision, json.encodeToString(next.checked()).toByteArray())
        db.withTransaction {
            db.replacePages(data, previous.revision)
            rememberImport(previous,updated)
        }
        updated
    }
    // Обе страницы отмены обновляются в той же транзакции, что и книга.
    internal suspend fun rememberImport(before: Document, after: Document) {
        if (before.book.bankHistory==after.book.bankHistory) return
        val key=after.space+":undo-import"
        if (after.book.bankHistory.values.sumOf { it.size } <= before.book.bankHistory.values.sumOf { it.size }) {
            db.pages().clear("pages|$key|")
            db.journal().remove(key)
            return
        }
        val payload=json.encodeToString(before.book).toByteArray()
        db.replacePages(vault.pack(key,after.revision,stamp(after.book)+payload))
    }

    private fun stamp(book: Book) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(json.encodeToString(book).toByteArray())

    internal suspend fun importBackup(current: Document): Document? {
        val key=current.space+":undo-import"
        val (revision,bytes)=db.unpack(key,vault) ?: return null
        if (revision!=current.revision || !bytes.copyOfRange(0,32).contentEquals(stamp(current.book))) return null
        return current.copy(revision=revision-1,book=json.decodeFromString<Book>(bytes.decodeToString(32)).checked())
    }

    suspend fun personalUndo(current: Document): Document? = withContext(Dispatchers.IO) {
        require(current.space in listOf("personal","demo"))
        importBackup(current)
    }

    private fun recoverySpace(space: String): String {
        require(space == "personal" || space == "demo")
        return "before-restore:$space"
    }

    suspend fun previousBook(space: String): Book? = withContext(Dispatchers.IO) {
        val key = recoverySpace(space)
        db.unpack(key, vault)?.let { row ->
            json.decodeFromString<Book>(row.second.decodeToString())
        }
    }

    /** Сохраняем одну точку возврата. Повторный откат меняет книги местами. */
    suspend fun restore(previous: Document, replacement: Book): Document = withContext(Dispatchers.IO) {
        val key = recoverySpace(previous.space)
        val before = vault.pack(key, previous.revision, json.encodeToString(previous.book).toByteArray())
        val result = previous.copy(revision = previous.revision + 1, book = replacement.checked())
        val after = vault.pack(result.space, result.revision, json.encodeToString(result.book).toByteArray())
        db.withTransaction {
            db.replacePages(after, previous.revision)
            db.replacePages(before)
        }
        result
    }

    fun close() = db.close()
}
