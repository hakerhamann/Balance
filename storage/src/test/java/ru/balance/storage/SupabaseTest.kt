package ru.balance.storage

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class SupabaseTest {
    private val server = MockWebServer()
    private val service = Supabase(server.url("/"), "public", OkHttpClient())
    private val session = """{"access_token":"one","refresh_token":"two","user":{"id":"a"},"expires_at":123}"""

    @After fun shutdown() = server.shutdown()

    @Test fun cleartextIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            Supabase("http://example.org", "public")
        }
    }

    @Test fun privateResume() = runBlocking {
        val lease = "b".repeat(32)
        server.enqueue(MockResponse().setBody("""{"nonce":"test"}"""))
        server.enqueue(MockResponse().setBody(session.dropLast(1) + ""","lease":"$lease"}"""))
        val value = service.device("wife") { nonce ->
            assertEquals("test",nonce)
            buildJsonObject { put("mode","resume") }
        }
        assertEquals(lease,value.lease)
        assertEquals("/device/v2/challenge",server.takeRequest().path)
        val login = server.takeRequest()
        assertEquals("/device/v2/login",login.path)
        assertEquals("""{"mode":"resume"}""",login.body.readUtf8())
    }

    @Test fun authLifecycle() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"id":"a"}"""))
        assertNull(service.register("me@example.org", "pwd"))
        assertEquals("/auth/v1/signup", server.takeRequest().path)

        server.enqueue(MockResponse().setBody(session))
        val active = service.login("me@example.org", "pwd")
        assertEquals(Session("one", "two", "a", 123), active)
        assertFalse(active.toString().contains("one"))
        val login = server.takeRequest()
        assertEquals("/auth/v1/token?grant_type=password", login.path)
        assertEquals("public", login.getHeader("apikey"))
        assertEquals("pwd", Json.parseToJsonElement(login.body.readUtf8()).jsonObject["password"]?.jsonPrimitive?.content)

        server.enqueue(MockResponse().setBody(session.replace("one", "three")))
        assertEquals("three", service.refresh(active.refreshToken).accessToken)
        assertEquals("/auth/v1/token?grant_type=refresh_token", server.takeRequest().path)

        server.enqueue(MockResponse().setResponseCode(204))
        service.logout(active.accessToken)
        val logout = server.takeRequest()
        assertEquals("/auth/v1/logout?scope=local", logout.path)
        assertEquals("Bearer one", logout.getHeader("Authorization"))

        server.enqueue(MockResponse().setBody("{}"))
        service.recover("me@example.org")
        assertEquals("/auth/v1/recover", server.takeRequest().path)
    }

    @Test fun rpcAndConflict() = runBlocking {
        val params = buildJsonObject { put("version", 1) }
        server.enqueue(MockResponse().setBody("[42]"))
        assertEquals(Json.parseToJsonElement("[42]"), service.rpc("one", "read_book", params))
        val request = server.takeRequest()
        assertEquals("/rest/v1/rpc/read_book", request.path)
        assertEquals("Bearer one", request.getHeader("Authorization"))
        assertEquals(params, Json.parseToJsonElement(request.body.readUtf8()))

        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"code":"40001","message":"private"}"""))
        val problem = runCatching { service.rpc("one", "save_book", params) }.exceptionOrNull() as SupabaseException
        assertEquals(409, problem.status)
        assertEquals("40001", problem.code)
        assertFalse(problem.toString().contains("private"))
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"code":"42501","message":"revoked"}"""))
        val denied = runCatching { service.rpc("one", "save_book", params) }.exceptionOrNull() as SupabaseException
        assertEquals(403, denied.status)
        assertFalse(denied.toString().contains("revoked"))
    }

    @Test fun realtimeJoinAndChange() = runBlocking {
        val family = "8f247d47-299b-4734-9c89-70c726b0c88b"
        val joined = LinkedBlockingQueue<Pair<WebSocket, JsonObject>>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = Json.parseToJsonElement(text).jsonObject
                joined.add(webSocket to msg)
                webSocket.send("""{"event":"phx_reply","ref":"1","payload":{"status":"ok","response":{"postgres_changes":[{"id":123}]}}}""")
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        }))
        withTimeout(8000) {
            val signals = Channel<Unit>(Channel.UNLIMITED)
            val job = launch(kotlinx.coroutines.Dispatchers.IO) { service.changes("one", family).collect { signals.send(Unit) } }
            val (socket, join) = joined.poll(1, TimeUnit.SECONDS)!!
            assertTrue(signals.tryReceive().isFailure)
            socket.send("""{"event":"system","topic":"realtime:balance-$family","payload":{"status":"ok","extension":"postgres_changes"}}""")
            signals.receive()
            val body = join.getValue("payload").jsonObject
            assertEquals(JsonPrimitive("one"), body["access_token"])
            val filter = body.getValue("config").jsonObject.getValue("postgres_changes").jsonArray.single().jsonObject
            assertEquals(JsonPrimitive("book_versions"), filter["table"])
            assertEquals(JsonPrimitive("family_id=eq.$family"), filter["filter"])
            socket.send("""{"event":"postgres_changes","topic":"realtime:balance-$family","payload":{}}""")
            signals.receive()
            job.cancelAndJoin()
        }
    }
}
