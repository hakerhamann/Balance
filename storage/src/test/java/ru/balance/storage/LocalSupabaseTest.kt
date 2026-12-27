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
        runBlocking { exchange(owner,partner,owner.signUp(),partner.signUp()) }
    }

    @Test fun privateVps() {
        assumeTrue(System.getenv("BALANCE_VPS_TEST") == "isolated")
        val trust = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply {
            load(null)
            java.io.File(checkNotNull(System.getenv("BALANCE_CA"))).inputStream().use {
                setCertificateEntry("balance",java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(it))
            }
        }
        val tm = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
        tm.init(trust)
        val manager = tm.trustManagers.single() as javax.net.ssl.X509TrustManager
        val tls = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null,arrayOf(manager),null) }
        fun client() = Supabase(checkNotNull(System.getenv("SUPABASE_URL")).toHttpUrl(),checkNotNull(System.getenv("SUPABASE_PUBLISHABLE_KEY")),
            OkHttpClient.Builder().sslSocketFactory(tls.socketFactory,manager)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build())
        val owner = client()
        val partner = client()
        val auth = checkNotNull(System.getenv("BALANCE_QA")).lines()
        runBlocking {
            val a = owner.login(auth[0],auth[1])
            val b = partner.login(auth[2],auth[3])
            val existing = owner.rpc(a.accessToken,"current_family",JsonObject(emptyMap())).jsonPrimitive.contentOrNull
            val joined = partner.rpc(b.accessToken,"current_family",JsonObject(emptyMap())).jsonPrimitive.contentOrNull
            check(joined == null || existing == joined)
            if (existing != null) {
                check(existing == System.getenv("BALANCE_QA_FAMILY"))
            }
            exchange(owner,partner,a,b,existing,joined != null)
        }
    }

    private suspend fun exchange(owner: Supabase,partner: Supabase,a: Session,b: Session,existing: String? = null, connected: Boolean = false) {
            withTimeout(90_000) {
                assertNotEquals(a.userId, b.userId)
                val family = existing ?: owner.rpc(a.accessToken, "create_family", buildJsonObject {
                    put("label", "Тест синхронизации")
                }).jsonPrimitive.content
                val args = buildJsonObject { put("f", family) }
                if (!connected) {
                    val invite = owner.rpc(a.accessToken, "invite_partner", args)
                    val joined = partner.rpc(b.accessToken, "join_family", buildJsonObject {
                        put("code", invite)
                    })
                    assertEquals(family, joined.jsonPrimitive.content)
                }

                suspend fun read() = partner.rpc(b.accessToken, "read_book", args).jsonObject
                val initial = read()
                assertEquals(JsonPrimitive(2), initial["slot"])
                val base = initial.getValue("version").jsonPrimitive.long
                if (existing == null) {
                    assertEquals(0L,base)
                    assertEquals(JsonNull, initial["book"])
                }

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
                        put("expected", base)
                        putJsonObject("book") { put("incomePlan", income) }
                    }
                    val update = saveParams(100_000)
                    val started = System.nanoTime()
                    val result = owner.rpc(a.accessToken, "save_book", update)
                    assertEquals(JsonPrimitive(base+1), result)
                    withTimeout(30_000) { signals.receive() }
                    val updated = read()
                    println("WSS и чтение, мс = " + (System.nanoTime() - started)/1_000_000)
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
                    val reverse = buildJsonObject {
                        put("f",family)
                        put("op",UUID.randomUUID().toString())
                        put("expected",base+1)
                        putJsonObject("book") { put("incomePlan",200_000) }
                    }
                    partner.rpc(b.accessToken,"save_book",reverse)
                    check(owner.rpc(a.accessToken,"read_book",args).jsonObject["book"] == reverse["book"])
                    if (System.getenv("BALANCE_VPS_TEST") == "isolated") {
                        owner.rpc(a.accessToken,"revoke_partner",args)
                        val denied = runCatching { read() }.exceptionOrNull() as? SupabaseException
                        check(denied?.code == "42501")
                    }
                } finally {
                    listener.cancelAndJoin()
                }
                owner.logout(a.accessToken)
                partner.logout(b.accessToken)
            }
    }
}
