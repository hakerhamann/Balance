package ru.balance.storage

import java.io.IOException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
data class Session(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val expiresAt: Long,
    val lease: String? = null
) {
    override fun toString() = "Session(скрыто)"
}

class SupabaseException(val status: Int, val code: String) :
    IOException("Ошибка облачного сервиса (HTTP $status)")

private fun JsonObject.string(field: String) =
    (this[field] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun malformed(): Nothing = throw IOException("Некорректный ответ сервера")

private fun JsonObject.session(): Session = Session(
    string("access_token") ?: malformed(),
    string("refresh_token") ?: malformed(),
    (get("user") as? JsonObject)?.string("id") ?: malformed(),
    string("expires_at")?.toLongOrNull()
        ?: (Instant.now().epochSecond + (string("expires_in")?.toLongOrNull() ?: malformed()))
)

private fun credentials(email: String, password: String) = buildJsonObject {
    put("email", email.trim())
    put("password", password)
}

private fun frame(topic: String, event: String, ref: String, payload: JsonObject) = buildJsonObject {
    put("topic", topic)
    put("event", event)
    put("ref", ref)
    put("payload", payload)
}.toString()

/** Transport only. Callers store/refresh sessions and reconcile after each invalidation. */
class Supabase internal constructor(
    private val endpoint: HttpUrl,
    private val key: String,
    private val client: OkHttpClient
) {
    constructor(url: String, key: String) : this(
        url.trimEnd('/').toHttpUrl(), key, OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(35, TimeUnit.SECONDS)
            .build()
    ) {
        require(endpoint.isHttps) { "Требуется HTTPS" }
    }

    init {
        require(endpoint.username.isEmpty() && endpoint.password.isEmpty())
        require(endpoint.query == null && endpoint.fragment == null)
        require(key.isNotBlank())
    }

    private fun url(path: String) = (endpoint.toString().trimEnd('/') + "/" + path).toHttpUrl()

    private suspend fun post(path: String, params: JsonObject, token: String? = null): JsonElement =
        suspendCancellableCoroutine { continuation ->
            val request = Request.Builder().url(url(path)).header("apikey", key)
                .apply { if (token != null) header("Authorization", "Bearer $token") }
                .post(params.toString().toRequestBody("application/json".toMediaType())).build()
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(IOException("Сервис недоступен"))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            val body = it.body?.string().orEmpty()
                            val data = runCatching { Json.parseToJsonElement(body) }.getOrNull()
                            if (!it.isSuccessful) {
                                val code = (data as? JsonObject)?.string("code").orEmpty()
                                throw SupabaseException(it.code, code)
                            }
                            if (body.isBlank()) JsonNull else data ?: malformed()
                        }
                    }
                    continuation.resumeWith(result)
                }
            })
        }

    internal suspend fun device(role: String, proof: (String) -> JsonObject): Session {
        val nonce = post("device/v2/challenge", buildJsonObject { put("role",role) })
            .jsonObject.string("nonce") ?: malformed()
        val data = post("device/v2/login", proof(nonce)).jsonObject
        val lease = data.string("lease") ?: malformed()
        if (!lease.matches(Regex("[a-f0-9]{32}"))) malformed()
        return data.session().copy(lease = lease)
    }

    suspend fun login(email: String, password: String): Session =
        (post("auth/v1/token?grant_type=password", credentials(email, password)) as? JsonObject
            ?: malformed()).session()

    suspend fun register(email: String, password: String): Session? {
        val data = post("auth/v1/signup", credentials(email, password)) as? JsonObject ?: malformed()
        if (data.string("access_token") != null) return data.session()
        if (data.string("id") == null && data["user"] !is JsonObject) malformed()
        return null
    }

    suspend fun recover(email: String) {
        post("auth/v1/recover", buildJsonObject { put("email", email.trim()) })
    }

    suspend fun refresh(refreshToken: String): Session =
        (post("auth/v1/token?grant_type=refresh_token", buildJsonObject {
            put("refresh_token", refreshToken)
        }) as? JsonObject ?: malformed()).session()

    suspend fun logout(accessToken: String) {
        post("auth/v1/logout?scope=local", JsonObject(emptyMap()), accessToken)
    }

    suspend fun rpc(accessToken: String, name: String, params: JsonObject): JsonElement {
        require(name.matches(Regex("[a-z_][a-z0-9_]*")))
        return post("rest/v1/rpc/$name", params, accessToken)
    }

    /** Emits on join and on changes. Events are only hints to re-read authoritative data via RPC. */
    fun changes(accessToken: String, familyId: String): Flow<Unit> = callbackFlow {
        val family = UUID.fromString(familyId).toString()
        val topic = "realtime:balance-$family"
        val payload = buildJsonObject {
            put("access_token", accessToken)
            putJsonObject("config") {
                putJsonArray("postgres_changes") {
                    addJsonObject {
                        put("event", "*")
                        put("schema", "public")
                        put("table", "book_versions")
                        put("filter", "family_id=eq.$family")
                    }
                }
            }
        }
        val target = url("realtime/v1/websocket").newBuilder()
            .addQueryParameter("vsn", "1.0.0").addQueryParameter("apikey", key).build()
        val pending = AtomicReference<String?>("1")
        var joined = false
        var subscribed = false
        fun disconnected() {
            close(IOException("Соединение с каналом обновлений потеряно"))
        }
        val socket = client.newWebSocket(Request.Builder().url(target).header("Authorization","Bearer $accessToken").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!webSocket.send(frame(topic, "phx_join", "1", payload))) disconnected()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
                    ?: return disconnected()
                val body = msg["payload"] as? JsonObject ?: return disconnected()
                when (msg.string("event")) {
                    "phx_reply" -> {
                        if (body.string("status") != "ok") return disconnected()
                        val ref = msg.string("ref") ?: return disconnected()
                        val expected = pending.get()
                        if (ref != expected || !pending.compareAndSet(expected, null)) return
                        if (ref == "1") {
                            val response = body["response"] as? JsonObject
                            val filters = response?.get("postgres_changes") as? JsonArray
                            if (filters.isNullOrEmpty()) return disconnected()
                            joined = true
                            if (subscribed) trySend(Unit)
                        }
                    }
                    "postgres_changes" -> if (msg.string("topic") == topic) trySend(Unit)
                    "system" -> {
                        if (body.string("status") == "error") return disconnected()
                        if (msg.string("topic") == topic && body.string("extension") == "postgres_changes" &&
                            body.string("status") == "ok") {
                            subscribed = true
                            if (joined) trySend(Unit)
                        }
                    }
                    "phx_error", "phx_close" -> disconnected()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = disconnected()
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = disconnected()
        })
        val heartbeat = launch {
            var counter = 2L
            while (true) {
                delay(25_000)
                val ref = (counter++).toString()
                if (!subscribed || !pending.compareAndSet(null, ref) ||
                    !socket.send(frame("phoenix", "heartbeat", ref, JsonObject(emptyMap())))
                ) {
                    disconnected()
                    break
                }
            }
        }
        awaitClose {
            heartbeat.cancel()
            if (!socket.close(1000, null)) socket.cancel()
        }
    }.conflate()
}
