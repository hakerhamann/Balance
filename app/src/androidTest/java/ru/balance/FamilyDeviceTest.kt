package ru.balance

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import ru.balance.domain.*
import ru.balance.storage.Document

/** Запускается только в DEV на специально выделенной паре аккаунтов. */
class FamilyDeviceTest {
    @Test fun exchange() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as BalanceApp
        val step = InstrumentationRegistry.getArguments().getString("balanceStep")
        assumeTrue(step != null && app.packageName == "ru.balance.dev" && BuildConfig.SUPABASE_URL.isNotEmpty())
        val cloud = app.cloud
        val input = File(app.cacheDir,"qa-input")
        runBlocking {
            withTimeout(180_000) {
                val data = input.readLines()
                check(input.delete())
                check(data.first().startsWith("qa") && data.first().endsWith("@example.org"))
                cloud.resume()
                if (!cloud.signedIn.value) cloud.authenticate(data[0],data[1],"Вход")
                val marker = File(app.cacheDir,"qa-active")
                if (step == "create" && cloud.document.value == null) {
                    cloud.connect("Тест устройств",false)
                    marker.writeText(cloud.document.value!!.space)
                }
                if (step == "join" && cloud.document.value == null) {
                    cloud.connect(data[2],true)
                    marker.writeText(cloud.document.value!!.space)
                }
                if (step == "revoked") {
                    cloud.document.value?.let { cloud.flush(it.space) }
                    check(!cloud.signedIn.value && cloud.document.value == null)
                    return@withTimeout
                }
                val doc = checkNotNull(cloud.document.value)
                check(marker.readText() == doc.space && doc.space.startsWith("cloud:"))
                suspend fun send(base: Document, book: Book) {
                    cloud.save(base,book)
                    if (step != "offline") {
                        check(cloud.flush(doc.space))
                        check(cloud.pending.value == 0)
                    }
                }
                when (step) {
                    "create" -> check(cloud.slot == 1)
                    "join" -> check(cloud.slot == 2)
                    "owner", "partner" -> {
                        val listener = launch { cloud.listen(doc.space) }
                        try {
                            suspend fun waitFor(condition: (Book) -> Boolean) =
                                cloud.document.filterNotNull().first { condition(it.book) }
                            if (step == "owner") {
                                delay(3000)
                                val wallet = Account("Тест",10000,id = "qa-wallet")
                                val book = doc.book.copy(accounts = listOf(wallet))
                                check(book.entries.isEmpty())
                                send(doc,book.post(Entry(Kind.EXPENSE,111,wallet.id,id="qa-entry")))
                                val revised = waitFor { it.entries.singleOrNull()?.amount == 222L }
                                check(revised.book.cash == 9778L && revised.book.revisions.isNotEmpty())
                                send(revised,revised.book.cancel("qa-entry"))
                                check(cloud.document.value!!.book.cash == 10000L)
                            } else {
                                val first = waitFor { it.entries.singleOrNull()?.amount == 111L }
                                val e = first.book.entries.single()
                                check(first.book.cash == 9889L)
                                send(first,first.book.revise(e,e.copy(amount=222)))
                                check(waitFor { it.entries.singleOrNull()?.cancelled == true }.book.cash == 10000L)
                            }
                        } finally { listener.cancelAndJoin() }
                    }
                    "offline", "parallel" -> {
                        val id = step!!
                        check(doc.book.entries.none { it.id == id })
                        send(doc,doc.book.post(Entry(Kind.INCOME,333,"qa-wallet",id=id)))
                        if (step == "offline") check(cloud.pending.value == 1)
                    }
                    "delivered" -> {
                        check(cloud.flush(doc.space))
                        check(cloud.pending.value == 0)
                        check(cloud.document.value!!.book.entries.count { it.id == "offline" } == 1)
                    }
                    "resolve" -> {
                        check(!cloud.flush(doc.space))
                        val remote = checkNotNull(cloud.alternative.value)
                        check(remote.book != doc.book)
                        cloud.resolve(remote,true)
                        check(cloud.flush(doc.space))
                        check(cloud.backup() == remote.book)
                        check(cloud.document.value!!.book == doc.book)
                    }
                    "revoke" -> cloud.revoke()
                    "logout" -> { cloud.logout(); marker.delete() }
                    else -> error("Неизвестный сценарий")
                }
                Unit
            }
        }
    }
}
