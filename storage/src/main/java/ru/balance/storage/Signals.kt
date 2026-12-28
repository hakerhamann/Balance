package ru.balance.storage

import android.content.Context
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import ru.balance.domain.*
import java.io.File

@Serializable data class Inbox(val scope: String="",val packages: Map<String,Bank> = emptyMap(),
    val items: List<BankSignal> = emptyList(),val dismissed: List<String> = emptyList())

/** Один разрешённый контекст на установку. Сырой текст никогда не сериализуется. */
class Signals internal constructor(context: Context,private val vault: Vault) {
    private val file=File(context.noBackupFilesDir,"signals")
    private val aad="balance-signals-1"
    @Synchronized private fun read(): Inbox = if (!file.exists()) Inbox() else
        Json.decodeFromString(vault.unseal(file.readBytes(),aad).decodeToString())
    private fun write(next: Inbox) {
        val bytes=vault.seal(Json.encodeToString(next).toByteArray(),aad)
        val tmp=File.createTempFile("signals",".tmp",file.parentFile)
        try {
            tmp.outputStream().use { it.write(bytes); it.fd.sync() }
            Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        } finally { tmp.delete() }
    }
    @Synchronized fun view(space: String) = read().takeIf { it.scope==space } ?: Inbox()
    @Synchronized fun configure(space: String, packages: Map<String,Bank>) {
        require(space=="personal" || space.startsWith("cloud:"))
        val old=read()
        require(old.scope==space || old.scope.isEmpty() || old.items.isEmpty() && old.packages.isEmpty())
        write(view(space).copy(scope=space,packages=packages))
    }
    @Synchronized fun forget(space: String) { if(read().scope==space) file.delete() }
    @Synchronized fun dismiss(space: String,id: String) {
        val old=read()
        if (old.scope==space) write(old.copy(items=old.items.filterNot { it.id==id },dismissed=(old.dismissed+id).takeLast(300)))
    }
    @Synchronized fun receive(pkg: String, key: String, time: Long, content: ()->String) {
        val old=read()
        val bank=old.packages[pkg] ?: return
        val item=SignalParser.read(bank,pkg,key,time,content()) ?: return
        if (item.id in old.dismissed || old.items.any { it.id==item.id }) return
        if (old.items.size<200) write(old.copy(items=old.items+item))
    }
}
