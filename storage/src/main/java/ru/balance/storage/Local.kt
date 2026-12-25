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
    @Query("SELECT * FROM Pending WHERE space=:space ORDER BY base LIMIT 1")
    abstract suspend fun first(space: String): Pending?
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

class Local internal constructor(private val context: Context, internal val vault: Vault) : BookRepository {
    constructor(context: Context) : this(context, Vault())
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
        val row = db.journal().read(space)
        if (row == null) save(Document(space, 0, Book()), if (space == "demo") demo() else Book())
        else Document(space, row.revision, json.decodeFromString<Book>(
            vault.unseal(row.payload, "$space:${row.revision}").decodeToString()))
    }

    override suspend fun save(previous: Document, next: Book): Document = withContext(Dispatchers.IO) {
        val updated = previous.copy(revision = previous.revision + 1, book = next)
        val data = vault.seal(json.encodeToString(next).toByteArray(), "${updated.space}:${updated.revision}")
        db.journal().commit(Snapshot(updated.space, updated.revision, data), null)
        updated
    }
    private fun recoverySpace(space: String): String {
        require(space == "personal" || space == "demo")
        return "before-restore:$space"
    }

    suspend fun previousBook(space: String): Book? = withContext(Dispatchers.IO) {
        val key = recoverySpace(space)
        db.journal().read(key)?.let { row ->
            json.decodeFromString<Book>(vault.unseal(row.payload, "$key:${row.revision}").decodeToString())
        }
    }

    /** Сохраняем одну точку возврата. Повторный откат меняет книги местами. */
    suspend fun restore(previous: Document, replacement: Book): Document = withContext(Dispatchers.IO) {
        val key = recoverySpace(previous.space)
        val before = vault.seal(json.encodeToString(previous.book).toByteArray(), "$key:${previous.revision}")
        val result = previous.copy(revision = previous.revision + 1, book = replacement.checked())
        val after = vault.seal(json.encodeToString(result.book).toByteArray(), "${result.space}:${result.revision}")
        db.withTransaction {
            db.journal().commit(Snapshot(result.space, result.revision, after), null)
            db.journal().write(Snapshot(key, previous.revision, before))
        }
        result
    }

    fun close() = db.close()
}
