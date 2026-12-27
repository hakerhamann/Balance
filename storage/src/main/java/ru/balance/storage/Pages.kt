package ru.balance.storage

import androidx.room.Dao
import androidx.room.Query
import androidx.room.withTransaction
import java.util.UUID

private const val PAGE = 256 * 1024
private const val MAX = 64 * 1024 * 1024

@Dao
internal interface Pages {
    @Query("SELECT count(*) FROM Pending WHERE space=:space")
    suspend fun pending(space: String): Int

    @Query("SELECT space FROM Snapshot WHERE substr(space,1,length(:prefix))=:prefix ORDER BY space DESC LIMIT 1")
    suspend fun newest(prefix: String): String?

    @Query("SELECT revision FROM Snapshot WHERE space=:space")
    suspend fun revision(space: String): Long?

    @Query("SELECT length(payload) FROM Snapshot WHERE space=:space")
    suspend fun length(space: String): Int

    @Query("SELECT substr(payload,:start,:size) FROM Snapshot WHERE space=:space")
    suspend fun slice(space: String, start: Int, size: Int): ByteArray

    @Query("DELETE FROM Snapshot WHERE substr(space,1,length(:prefix))=:prefix")
    suspend fun clear(prefix: String)
}

private fun prefix(space: String) = "pages|$space|"

/** Манифест и страницы имеют общий случайный идентификатор записи, включая повторное восстановление. */
internal fun Vault.pack(space: String, revision: Long, bytes: ByteArray): List<Snapshot> {
    require(bytes.size <= MAX) { "Книга превышает 64 МиБ" }
    val context = "$space:$revision"
    if (bytes.size <= PAGE) return listOf(Snapshot(space, revision, seal(bytes, context)))
    val token = UUID.randomUUID().toString()
    val pages = ArrayList<Snapshot>()
    for (offset in bytes.indices step PAGE) {
        val i = pages.size
        val part = bytes.copyOfRange(offset, minOf(bytes.size, offset + PAGE))
        pages += Snapshot(prefix(space) + i, revision, seal(part, "$context:$token:$i"))
    }
    pages += Snapshot(space, revision, seal("pages:$token:${bytes.size}".toByteArray(), context))
    return pages
}

internal suspend fun LocalDb.replacePages(rows: List<Snapshot>, expected: Long? = null) = withTransaction {
    val root = rows.last()
    if (expected != null) check((pages().revision(root.space) ?: 0L) == expected)
    pages().clear(prefix(root.space))
    rows.forEach { journal().write(it) }
}

internal suspend fun LocalDb.unpack(space: String, vault: Vault): Pair<Long, ByteArray>? = withTransaction {
    val revision = pages().revision(space) ?: return@withTransaction null
    val context = "$space:$revision"
    // Включая старую однострочную книгу, не помещающуюся в CursorWindow.
    val length = pages().length(space)
    require(length in 28..MAX + 28)
    val raw = ByteArray(length)
    for (offset in raw.indices step PAGE) pages().slice(space, offset + 1, PAGE).copyInto(raw, offset)
    val header = vault.unseal(raw, context)
    if (header.firstOrNull() != 'p'.code.toByte()) return@withTransaction revision to header
    val (tag, token, lengthText) = header.decodeToString().split(':')
    val size = lengthText.toInt()
    require(tag == "pages" && size in (PAGE + 1)..MAX)
    val result = ByteArray(size)
    for (offset in result.indices step PAGE) {
        val i = offset / PAGE
        val part = checkNotNull(journal().read(prefix(space) + i))
        check(part.revision == revision)
        val plain = vault.unseal(part.payload, "$context:$token:$i")
        check(plain.size == minOf(PAGE, size - offset))
        plain.copyInto(result, offset)
    }
    revision to result
}
