package io.github.kuddev.pebrel.mobile.connection

import android.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.net.InetAddress
import java.net.Socket
import javax.net.SocketFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PiReaderConnectionTest {
    private val token = "a".repeat(43)
    private fun invitation(url: String, pin: String): String = "pebrel-pi:" + Base64.encodeToString(
        JSONObject().put("version",1).put("url",url).put("pin",pin).put("token",token).toString().toByteArray(),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun page(generation: String = "g1", before: String = "null", start: Int = 0, id: String = "a", text: String = "answer") =
        """{"protocol":"pebrel.pi.reader","version":1,"pane":"42","session":"native","generation":"$generation",
            "state":"finished","cwd":"fixture","before":$before,"range_start":$start,"revision":"$id-$text",
            "messages":[{"id":"$id","position":$start,"role":"assistant","text":"$text","complete":true,"truncated":false}]}"""

    private fun fixture(test: (MockWebServer, PiReaderInvitation) -> Unit) {
        val certificate = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val pin = "sha256/" + Base64.encodeToString(MessageDigest.getInstance("SHA-256")
            .digest(certificate.certificate.publicKey.encoded), Base64.NO_WRAP)
        MockWebServer().use { server ->
            server.useHttps(tls.sslSocketFactory(),false);server.start()
            test(server,PiReaderInvitation.parse(invitation(server.url("/").toString(),pin)))
        }
    }

    @Test fun pairedFilesVerifyContentAndRefuseStaleDownloads() = fixture { server, invite ->
        val files = PiFiles(invite)
        val bytes = "<html>示例</html>".toByteArray()
        val digest = fileDigest(bytes)
        try { runBlocking {
            server.enqueue(MockResponse().setBody("""{"version":1,"outbox":"Outbox","files":[{"name":"demo.html","id":"$digest","size":${bytes.size}}]}"""))
            val file = files.list().files.single()
            assertEquals("Bearer $token", server.takeRequest().getHeader("Authorization"))
            server.enqueue(MockResponse().setBody(okio.Buffer().write(bytes)).setHeader("X-Content-SHA256", digest))
            assertArrayEquals(bytes, files.download(file))
            assertEquals(digest, server.takeRequest().requestUrl!!.queryParameter("file"))
            server.enqueue(MockResponse().setBody(okio.Buffer().write(bytes)).setHeader("X-Content-SHA256", "0".repeat(64)))
            assertTrue(runCatching { files.download(file) }.isFailure)
            server.takeRequest()
            server.enqueue(MockResponse().setResponseCode(409))
            assertEquals("file_changed", (runCatching { files.download(file) }.exceptionOrNull() as DesktopRpcFailure).code)
            server.takeRequest()
            val pending = async(start = CoroutineStart.UNDISPATCHED) { files.upload("demo.html", bytes) }
            val post = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertArrayEquals(bytes, post.body.readByteArray())
            assertEquals(digest, post.getHeader("X-Content-SHA256"))
            val id = post.requestUrl!!.queryParameter("id")
            val path = "C:/Inbox/$id/demo.html"
            server.enqueue(MockResponse().setBody("""{"id":"$id","sha256":"$digest","size":${bytes.size},"path":"$path"}"""))
            assertEquals(path, pending.await())
            assertTrue(runCatching { files.upload("big.png", ByteArray(TRANSFER_LIMIT + 1)) }.isFailure)
            assertEquals(5, server.requestCount)
        } } finally { files.close() }
    }

    @Test fun uploadUsesAcknowledgedOffsetsAndNeedsExplicitRetry() = fixture { server, invite ->
        val files = PiFiles(invite)
        val bytes = ByteArray(UPLOAD_BLOCK + 237) { (it % 251).toByte() }
        val file = PendingUpload("test.png", bytes)
        val progress = mutableListOf<Int>()
        val ack = JSONObject().put("id", file.id).put("size", bytes.size).put("sha256", file.digest)
        val path = "D:/Inbox/${file.id}/test.png"
        try { runBlocking {
            server.enqueue(MockResponse().setBody("""{"version":1,"chunkBytes":65536,"outbox":"Outbox","files":[]}"""))
            assertTrue(files.list().blocks)
            server.takeRequest()
            server.enqueue(MockResponse().setBody(ack.put("received", 12).toString()))
            assertTrue(runCatching { files.upload(file) { progress += it } }.isFailure)
            assertEquals(0, file.confirmed)
            assertEquals(2, server.requestCount)
            server.takeRequest()
            server.enqueue(MockResponse().setBody(ack.put("received", UPLOAD_BLOCK).toString()))
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            assertTrue(runCatching { files.upload(file) { progress += it } }.isFailure)
            val first = server.takeRequest()
            assertEquals("0", first.requestUrl!!.queryParameter("offset"))
            assertEquals(bytes.size.toString(), first.requestUrl!!.queryParameter("total"))
            assertArrayEquals(bytes.copyOf(UPLOAD_BLOCK), first.body.readByteArray())
            assertEquals(listOf(UPLOAD_BLOCK), progress)
            assertEquals(4, server.requestCount)
            val lost = server.takeRequest()
            server.enqueue(MockResponse().setBody(ack.put("path", path).toString()))
            assertEquals(path, files.upload(file) { progress += it })
            val retry = server.takeRequest()
            assertEquals(lost.path, retry.path)
            assertEquals(UPLOAD_BLOCK.toString(), retry.requestUrl!!.queryParameter("offset"))
            assertArrayEquals(bytes.copyOfRange(UPLOAD_BLOCK, bytes.size), retry.body.readByteArray())
            assertEquals(listOf(UPLOAD_BLOCK, bytes.size), progress)
        } } finally { files.close() }
    }

    @Test fun invitationRejectsCleartextCredentialsAndMalformedPins() {
        val pin="sha256/" + "a".repeat(43) + "="
        for (url in listOf("http://localhost:1234", "https://user@localhost:1234", "https://localhost:1234/path", "https://localhost:1234/?query=x")) {
            assertTrue(runCatching { PiReaderInvitation.parse(invitation(url,pin)) }.isFailure)
        }
        assertTrue(runCatching { PiReaderInvitation.parse(invitation("https://localhost:1234","bad")) }.isFailure)
        assertTrue(runCatching { PiReaderInvitation.parse("x".repeat(2000)) }.isFailure)
    }

    @Test fun pinnedHttpsReadsAndRefreshesWithoutDuplicatingMessages() = fixture { server, invite ->
        val client=PiReaderConnection(invite,42,"native") { true }
        try { runBlocking {
            server.enqueue(MockResponse().setBody(page(text="first")))
            assertTrue(client.refresh())
            val request=server.takeRequest()
            assertEquals("Bearer $token",request.getHeader("Authorization"))
            assertEquals("42",request.requestUrl!!.queryParameter("pane"))
            assertEquals("native",request.requestUrl!!.queryParameter("session"))
            server.enqueue(MockResponse().setBody(page(text="updated")))
            client.refresh()
            assertEquals(listOf("updated"),client.state.value.messages.map { it.text })
            assertEquals("g1",server.takeRequest().requestUrl!!.queryParameter("generation"))
            assertFalse(client.state.value.canSend)
            assertTrue(runCatching { client.send("do work") }.exceptionOrNull() is DesktopRpcFailure)
        } } finally { client.close() }
    }

    @Test fun olderPagesMergeAndChangedBranchFailsClosed() = fixture { server, invite ->
        val client=PiReaderConnection(invite,42,"native") { true }
        try { runBlocking {
            server.enqueue(MockResponse().setBody(page(before="2",start=2,id="new")))
            client.refresh()
            server.enqueue(MockResponse().setBody(page(start=0,id="old")))
            client.refresh(older=true)
            assertEquals(listOf("old","new"),client.state.value.messages.map { it.id })
            assertNull(client.state.value.before)
            server.enqueue(MockResponse().setBody(page(generation="other")))
            assertEquals("conversation_identity_changed",(runCatching { client.refresh() }.exceptionOrNull() as DesktopRpcFailure).code)
        } } finally { client.close() }
    }

    @Test fun cacheRestoresBodyButNeverAuthorityAndDoesNotSpliceMissingPages() = fixture { server, invite ->
        val cache = ConversationCache()
        val first = PiReaderConnection(invite, 42, "native", cache = cache, cacheKey = "pane") { true }
        try { runBlocking {
            server.enqueue(MockResponse().setBody(page(start = 0, id = "old", text = "Cached history")))
            first.refresh()
        } } finally { first.close() }
        val next = PiReaderConnection(invite, 42, "native", cache = cache, cacheKey = "pane") { true }
        try { runBlocking {
            assertEquals("Cached history", next.state.value.messages.single().text)
            assertFalse(next.state.value.canSend)
            assertNull(next.state.value.pi?.question)
            server.enqueue(MockResponse().setBody(page(before = "20", start = 20, id = "new")))
            next.refresh()
            assertEquals("old", next.state.value.messages.single().id)
            assertTrue(next.state.value.hasNewer)
            server.enqueue(MockResponse().setBody(page(before = "20", start = 20, id = "new")))
            next.latest()
            assertEquals("new", next.state.value.messages.single().id)
            assertFalse(next.state.value.hasNewer)
        } } finally { next.close() }
    }

    @Test fun wrongCertificateAndForeignSessionAreRejected() = fixture { server, invite ->
        val wrong=PiReaderInvitation(invite.url,"sha256/"+Base64.encodeToString(ByteArray(32),Base64.NO_WRAP),token)
        val client=PiReaderConnection(wrong,42,"native") { true }
        try { runBlocking {
            server.enqueue(MockResponse().setBody(page()))
            assertTrue(runCatching { client.refresh() }.isFailure)
        } } finally { client.close() }
        val foreign=PiReaderConnection(invite,42,"different") { true }
        try { runBlocking {
            assertEquals("conversation_identity_changed",(runCatching { foreign.refresh() }.exceptionOrNull() as DesktopRpcFailure).code)
        } } finally { foreign.close() }
    }

    @Test fun rejectedAuthenticationAndOversizedResponsesDoNotPublishData() = fixture { server, invite ->
        val client=PiReaderConnection(invite,42,"native") { true }
        try { runBlocking {
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"pi_reader_auth"}"""))
            assertEquals("pi_reader_auth",(runCatching { client.refresh() }.exceptionOrNull() as DesktopRpcFailure).code)
            server.enqueue(MockResponse().setBody("x".repeat(512*1024+1)))
            assertEquals("pi_reader_limit",(runCatching { client.refresh() }.exceptionOrNull() as DesktopRpcFailure).code)
            assertFalse(client.state.value.loaded)
        } } finally { client.close() }
    }

    @Test fun closingAnIdleReaderIsRepeatableAndPreventsNewRequests() = fixture { server, invite ->
        val client = PiReaderConnection(invite, 42, "native") { true }
        runBlocking {
            server.enqueue(MockResponse().setBody(page()))
            client.refresh()
            val previous = client.state.value
            val cleanup = client.close()
            assertSame(cleanup, client.close())
            cleanup.join()
            assertEquals("desktop_session_changed",
                (runCatching { client.refresh() }.exceptionOrNull() as DesktopRpcFailure).code)
            assertSame(previous, client.state.value)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun interruptedReadRetriesOnceWithoutPublishingPartialData() = fixture { server, invite ->
        val client = PiReaderConnection(invite, 42, "native") { true }
        try { runBlocking {
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            server.enqueue(MockResponse().setBody(page(text = "recovered")))
            client.refresh()
            assertEquals("recovered", client.state.value.messages.single().text)
            assertEquals(2, server.requestCount)
            repeat(2) { assertEquals("GET", server.takeRequest().method) }
        } } finally { client.close() }
    }

    @Test fun twoInterruptedReadsStopAndNeverRetryAuthorizationFailures() = fixture { server, invite ->
        val client = PiReaderConnection(invite, 42, "native") { true }
        try { runBlocking {
            repeat(2) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
            assertTrue(runCatching { client.refresh() }.isFailure)
            assertEquals(2, server.requestCount)
            assertFalse(client.state.value.loaded)
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"pi_reader_auth"}"""))
            assertEquals("pi_reader_auth", (runCatching { client.refresh() }.exceptionOrNull() as DesktopRpcFailure).code)
            assertEquals(3, server.requestCount)
        } } finally { client.close() }
    }

    @Test fun closingDuringAReadCancelsTheRequestWithoutPublishingIt() = fixture { server, invite ->
        val client = PiReaderConnection(invite, 42, "native") { true }
        runBlocking {
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val pending = async(start = CoroutineStart.UNDISPATCHED) { runCatching { client.refresh() } }
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            client.close().join()
            assertTrue(pending.await().isFailure)
            assertFalse(client.state.value.loaded)
            assertTrue(client.state.value.messages.isEmpty())
        }
    }

    @Test fun tlsSocketCleanupRunsOffTheCallerAndContainsRuntimeFailures() = fixture { server, invite ->
        val caller = Thread.currentThread()
        val closingThread = AtomicReference<Thread>()
        val sockets = object : SocketFactory() {
            override fun createSocket(): Socket = object : Socket() {
                override fun close() {
                    closingThread.set(Thread.currentThread())
                    super.close()
                    throw IllegalStateException("Simulated platform socket close failure")
                }
            }
            override fun createSocket(h: String, p: Int): Socket = error("Unexpected socket overload")
            override fun createSocket(h: String, p: Int, a: InetAddress, l: Int): Socket = error("Unexpected socket overload")
            override fun createSocket(a: InetAddress, p: Int): Socket = error("Unexpected socket overload")
            override fun createSocket(a: InetAddress, p: Int, b: InetAddress, l: Int): Socket = error("Unexpected socket overload")
        }
        val base = OkHttpClient.Builder().socketFactory(sockets).build()
        val client = PiReaderConnection(invite, 42, "native", base) { true }
        runBlocking {
            server.enqueue(MockResponse().setBody(page()))
            client.refresh()
            client.close().join()
            assertNotNull(closingThread.get())
            assertNotSame(caller, closingThread.get())
            assertTrue(base.dispatcher.executorService.isShutdown)
        }
    }

    @Test fun sendingUsesCurrentIdentityAndPublishesQueueReceipt() = fixture { server, invite ->
        val client = PiReaderConnection(invite, 42, "native") { true }
        try { runBlocking {
            server.enqueue(MockResponse().setBody(JSONObject(page()).put("can_send",true).toString()))
            client.refresh(); server.takeRequest()
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    assertEquals("POST",request.method)
                    assertEquals("/v1/actions",request.requestUrl!!.encodedPath)
                    assertEquals("g1",request.requestUrl!!.queryParameter("generation"))
                    assertEquals("native",request.requestUrl!!.queryParameter("session"))
                    val body=JSONObject(request.body.readUtf8())
                    return MockResponse().setBody(JSONObject().put("ok",true).put("id",body.getString("id"))
                        .put("generation","g1").put("delivery",if(body.getString("action")=="stop") "stopped" else "queued").toString())
                }
            }
            client.send("Review the function")
            assertEquals("queued",client.delivery.value?.kind)
            client.key("Esc")
            assertEquals("stopped",client.delivery.value?.kind)
        } } finally { client.close() }
    }

    @Test fun unknownDeliveryIsNotAutomaticallyRetriedAndManualRetryKeepsId() = fixture { server, invite ->
        val client = PiReaderConnection(invite, 42, "native") { true }
        try { runBlocking {
            server.enqueue(MockResponse().setBody(JSONObject(page()).put("can_send",true).toString()))
            client.refresh(); server.takeRequest()
            val ids = java.util.Collections.synchronizedList(mutableListOf<String>())
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val id=JSONObject(request.body.readUtf8()).getString("id"); ids.add(id)
                    return if (ids.size==1) MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    else MockResponse().setBody(JSONObject().put("id",id).put("generation","g1")
                        .put("ok",true).put("delivery","sent").toString())
                }
            }
            assertEquals("delivery_unknown", (runCatching { client.send("Review cancellation handling") }
                .exceptionOrNull() as DesktopRpcFailure).code)
            assertEquals(1, ids.size)
            client.send("Review cancellation handling")
            assertEquals(2, ids.size); assertEquals(ids[0],ids[1])
        } } finally { client.close() }
    }

    @Test fun questionnaireAnswersUseIdentityAndRetryIdThenRejectStaleQuestions() = fixture { server, invite ->
        val client = PiReaderConnection(invite, 42, "native") { true }
        try { runBlocking {
            val pending = JSONObject("""{"id":"q","questions":[{"question":"Format?","options":[{"label":"A"},{"label":"B"}]}]}""")
            server.enqueue(MockResponse().setBody(JSONObject(page()).put("can_send", true)
                .put("state", "waiting_input").put("question", pending).toString()))
            client.refresh(); server.takeRequest()
            val question = client.state.value.pi!!.question!!
            val ids = mutableListOf<String>()
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    if (request.method == "GET") return MockResponse().setBody(JSONObject(page()).put("can_send", true).toString())
                    val body = JSONObject(request.body.readUtf8())
                    assertEquals("g1", request.requestUrl!!.queryParameter("generation"))
                    assertEquals("native", request.requestUrl!!.queryParameter("session"))
                    assertEquals("answer", body.getString("action"))
                    assertEquals("q", body.getString("question_id"))
                    assertEquals("中文\nKeep drafts", body.getJSONArray("answers").getJSONObject(0).getString("answer"))
                    ids.add(body.getString("id"))
                    return if (ids.size == 1) MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    else MockResponse().setBody(JSONObject().put("ok", true).put("generation", "g1")
                        .put("id", ids.last()).put("delivery", "answered").toString())
                }
            }
            val answers = listOf(PiAnswer(0, "custom", "中文\nKeep drafts"))
            assertEquals("delivery_unknown", (runCatching { client.answer(question, answers) }.exceptionOrNull() as DesktopRpcFailure).code)
            assertEquals(1, ids.size)
            client.answer(question, answers)
            assertEquals(ids[0], ids[1]); assertEquals("answered", client.delivery.value?.kind)
            client.refresh()
            assertEquals("prompt_changed", (runCatching { client.answer(question, answers) }.exceptionOrNull() as DesktopRpcFailure).code)
            assertEquals(2, ids.size)
        } } finally { client.close() }
    }
}
