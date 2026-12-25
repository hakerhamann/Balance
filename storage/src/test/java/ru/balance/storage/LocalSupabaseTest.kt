package ru.balance.storage

import java.net.Proxy
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only for a disposable Supabase CLI instance with automatic email confirmation. */
class LocalSupabaseTest {
    private fun localClient(key: String) = Supabase(
        "http://127.0.0.1:54321/".toHttpUrl(),
        key,
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    )

    private suspend fun Supabase.signUp(): Session = checkNotNull(
        register("balance-${UUID.randomUUID()}@example.org", "Aa1!${UUID.randomUUID()}")
    ) { "Для локального теста отключите подтверждение почты при регистрации" }

    @Test fun partnersReceiveChangesAndRejectStaleUpdates() {
        val key = System.getenv("BALANCE_LOCAL_ANON_KEY").orEmpty()
        assumeTrue("Нужен локальный Supabase и BALANCE_LOCAL_ANON_KEY", key.isNotBlank())
        val owner = localClient(key)
        val partner = localClient(key)
        runBlocking {
            withTimeout(90_000) {
                val a = owner.signUp()
                val b = partner.signUp()
                assertNotEquals(a.userId, b.userId)
                val family = owner.rpc(a.accessToken, "create_family", buildJsonObject {
                    put("label", "Тест синхронизации")
                }).jsonPrimitive.content
                val args = buildJsonObject { put("f", family) }
                val invite = owner.rpc(a.accessToken, "invite_partner", args)
                val joined = partner.rpc(b.accessToken, "join_family", buildJsonObject {
                    put("code", invite)
                })
                assertEquals(family, joined.jsonPrimitive.content)

                suspend fun read() = partner.rpc(b.accessToken, "read_book", args).jsonObject
                val initial = read()
                assertEquals(JsonPrimitive(2), initial["slot"])
                assertEquals(JsonPrimitive(0), initial["version"])
                assertEquals(JsonNull, initial["book"])

                val signals = Channel<Unit>(Channel.UNLIMITED)
                val listener = launch {
                    partner.changes(b.accessToken, family).collect { signals.send(Unit) }
                }
                try {
                    // The initial join signal is not a change notification.
                    withTimeout(20_000) { signals.receive() }
                    fun saveParams(income: Long) = buildJsonObject {
                        put("f", family)
                        put("op", UUID.randomUUID().toString())
                        put("expected", 0)
                        putJsonObject("book") { put("incomePlan", income) }
                    }
                    val update = saveParams(100_000)
                    val result = owner.rpc(a.accessToken, "save_book", update)
                    assertEquals(JsonPrimitive(1), result)
                    withTimeout(30_000) { signals.receive() }
                    val updated = read()
                    assertEquals(result, updated["version"])
                    assertEquals(update["book"], updated["book"])

                    // Retrying the identical request returns its receipt without advancing the version.
                    assertEquals(result, owner.rpc(a.accessToken, "save_book", update))
                    try {
                        partner.rpc(b.accessToken, "save_book", saveParams(200_000))
                        fail("Запись с устаревшей версией прошла без конфликта")
                    } catch (problem: SupabaseException) {
                        assertEquals("40001", problem.code)
                    }
                    assertEquals(updated, read())
                } finally {
                    listener.cancelAndJoin()
                }
                owner.logout(a.accessToken)
                partner.logout(b.accessToken)
            }
        }
    }
}
