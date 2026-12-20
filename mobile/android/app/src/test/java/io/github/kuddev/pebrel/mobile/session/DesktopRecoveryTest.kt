package io.github.kuddev.pebrel.mobile.session

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.terminal.TerminalViewport
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DesktopRecoveryTest {
    @Test fun failedFreshHistoryReadDoesNotGrantReaderTerminalInput() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val link = Link(historySupported = true)
        val repository = SessionRepository(ApplicationProvider.getApplicationContext(), loadSavedRelays = { emptyList() }) { link }
        link.intercept = { request ->
            if (request.optString("method") == "pane.read") {
                link.receive(JSONObject().put("id", request.getString("id")).put("ok", false)
                    .put("error", JSONObject().put("code", "runtime_unavailable")))
                true
            } else false
        }
        var watcher: Job? = null
        var input: DesktopTerminalInput? = null
        try {
            repository.foregroundChanged(true)
            repository.connectRelay(RelayProfile("wss://example.com", "history-fail", "a".repeat(43), "PC"))
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            val desktop = repository.desktops.value.single()
            val pane = desktop.panes.single()
            input = repository.desktopInput(desktop.id, pane, observation = "fresh")
            watcher = launch { repository.watchDesktop(desktop.id, pane, "fresh") }
            awaitState { repository.output.value.historyFailed }
            assertNull(repository.output.value.observation)
            assertFalse(input.text("must wait for a real screen"))
            runCurrent()
            assertTrue(link.methods.none { it == "pane.prompt" })
        } finally { watcher?.cancel(); input?.close(); repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun failedHistoryReadOnResumeKeepsThePreviousPageUntilRetry() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val link = Link(historySupported = true)
        val repository = SessionRepository(ApplicationProvider.getApplicationContext(), loadSavedRelays = { emptyList() }) { link }
        val phase = AtomicInteger(0)
        link.intercept = { request ->
            if (request.optString("method") != "pane.read") false
            else {
                val response = JSONObject().put("id", request.getString("id"))
                val stage = phase.get()
                if (stage == 1) {
                    response.put("ok", false).put("error", JSONObject().put("code", "runtime_unavailable"))
                } else {
                    val glyph = if (stage == 0) "a" else "b"
                    response.put("ok", true).put("result", JSONObject("""{"text":"$glyph","screen":{
                        "version":1,"columns":1,"rows":[[["$glyph",1,0,0,0]],[["z",1,0,0,0]]],
                        "palette":[],"cursor":[0,1,1],"wrapped":[false,false],
                        "history":{"first":40,"oldest":40,"end":42,"live_start":41,"live_rows":1,"application_scroll":false}}}"""))
                }
                link.receive(response)
                true
            }
        }
        val observation = "resume-history"
        val savedViewport = TerminalViewport(40, 40, false)
        var watcher: Job? = null
        var input: DesktopTerminalInput? = null
        try {
            repository.setTerminalColors(IntArray(19))
            repository.foregroundChanged(true)
            repository.connectRelay(RelayProfile("wss://example.com", observation, "a".repeat(43), "PC"))
            awaitState(stage = "desktop with input permission") {
                repository.desktops.value.singleOrNull()?.let { it.status == "ready" && it.allowInput } == true
            }
            val desktop = repository.desktops.value.single()
            val pane = desktop.panes.single()
            watcher = launch { repository.watchDesktop(desktop.id, pane, observation) }
            awaitState(stage = "initial history page") { repository.output.value.observation == observation }
            val original = repository.output.value
            assertEquals("a", original.frame?.rows?.first()?.text)
            repository.desktopViewport(desktop.id, pane, savedViewport, original.readOwner)
            repository.foregroundChanged(false)
            watcher.cancelAndJoin()

            phase.set(1)
            repository.foregroundChanged(true)
            input = repository.desktopInput(desktop.id, pane, observation = observation)
            watcher = launch { repository.watchDesktop(desktop.id, pane, observation) }
            awaitState(stage = "failed history read on resume") { repository.output.value.historyFailed }
            assertNull(repository.output.value.observation)
            assertFalse(input.text("must wait for the resumed read"))
            assertSame("keep the visible page during a failed resumed read", original.frame, repository.output.value.frame)
            assertEquals("a", repository.output.value.text)
            assertEquals(savedViewport, repository.output.value.viewport)
            assertEquals(40L, link.requests.last { it.optString("method") == "pane.read" }.getJSONObject("params")
                .getJSONObject("screen_history").getLong("start"))

            phase.set(2)
            repository.readDesktop(desktop.id, pane)
            awaitState(stage = "successful history retry") { repository.output.value.observation == observation }
            assertFalse(repository.output.value.historyFailed)
            assertEquals("b", repository.output.value.frame?.rows?.first()?.text)
            assertEquals(savedViewport, repository.output.value.viewport)
        } finally {
            watcher?.cancel()
            input?.close()
            repository.foregroundChanged(false)
            repository.closeAll()
            Dispatchers.resetMain()
        }
    }

    @Test fun conversationReadStartedBeforeAnAnswerCannotRestoreOldButtons() = runTest {
        fun page(prompt: Boolean) = JSONObject().put("identity", JSONObject().put("kind", "codex").put("session_id", "native").put("epoch", 4))
            .put("unchanged", false).put("messages", org.json.JSONArray()).put("revision", "revision")
            .put("before", JSONObject.NULL).put("can_send", !prompt).put("state", if (prompt) "waiting_input" else "finished")
            .put("prompt", if (prompt) JSONObject().put("id", "first-question").put("text", "Choose scope")
                .put("options", org.json.JSONArray(listOf("Current", "All"))).put("selected", 0) else JSONObject.NULL)
        val cache = ConversationCache()
        var pendingRead: CompletableDeferred<JSONObject>? = null
        val writes = mutableListOf<String>()
        val client = DesktopConversation(ConversationIdentity("codex", "native"), "view", cache,
            request = { method, _ ->
                if (method == "conversation.read") pendingRead?.await() ?: page(true)
                else { writes += method; JSONObject().put("accepted", true) }
            }, availability = { null })
        client.refresh()
        val prompt = checkNotNull(client.state.value.prompt)
        pendingRead = CompletableDeferred()
        val read = launch { client.refresh() }
        runCurrent()
        client.choose(prompt, 1)
        pendingRead!!.complete(page(true))
        read.join()
        assertNull(client.state.value.prompt)
        assertFalse(client.state.value.canSend)
        assertEquals(listOf("conversation.choose"), writes)
        assertTrue(runCatching { client.choose(prompt, 0) }.exceptionOrNull() is DesktopRpcFailure)
        val restored = checkNotNull(cache.get("view"))
        assertNull(restored.identity.epoch)
        assertNull(restored.prompt)
        assertFalse(restored.canSend)
    }

    @Test fun conversationKeyRechecksOwnershipAndNeverReplaysAfterAnUncertainReply() = runTest {
        var available: String? = null
        val sent = mutableListOf<String>()
        val client = DesktopConversation(ConversationIdentity("claude", "native"), "key-view", ConversationCache(),
            request = { method, params ->
                if (method == "conversation.read") JSONObject("""{"identity":{"kind":"claude","session_id":"native","epoch":8},"messages":[],"unchanged":false,"revision":"r","before":null,"can_send":true,"state":"finished","prompt":null}""")
                else { sent += params.getString("key"); throw java.io.IOException("response lost") }
            }, availability = { available })
        client.refresh()
        assertTrue(runCatching { client.key("Ctrl+C") }.isFailure)
        assertFalse(client.state.value.canSend)
        available = "conversation_identity_changed"
        assertTrue(runCatching { client.key("Esc") }.exceptionOrNull() is DesktopRpcFailure)
        assertEquals(listOf("Ctrl+C"), sent)
    }

    private class Link(private val autoSnapshot: Boolean = true, private val scrollSupported: Boolean = false, private val historySupported: Boolean = false,
                       private val failure: DesktopFailureKind? = null, private val stallOpen: Boolean = false) : DesktopTransport {
        lateinit var receive: (JSONObject) -> Unit
        lateinit var lost: (Throwable?) -> Unit
        var closed = false
        var intercept: ((JSONObject) -> Boolean)? = null
        val methods = java.util.concurrent.CopyOnWriteArrayList<String>()
        val requests = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        override suspend fun open(allowInput: Boolean, receive: (JSONObject) -> Unit, disconnected: (Throwable?) -> Unit) {
            this.receive = receive
            lost = disconnected
            if (stallOpen) awaitCancellation()
            failure?.let { throw DesktopConnectionFailure(it) }
            receive(JSONObject().put("type", "mobile.ready").put("protocol", "pebrel.mobile.relay").put("version", 1)
                .put("capabilities", JSONObject().put("input", true).put("terminal_scroll", scrollSupported).put("terminal_history", historySupported)))
        }
        override fun send(frame: JSONObject) {
            val method = frame.getString("method")
            methods += method
            requests += JSONObject(frame.toString())
            if (intercept?.invoke(frame) == true) return
            receive(JSONObject().put("id", frame.getString("id")).put("ok", true).put("result", JSONObject()))
            if (method == "events.subscribe" && autoSnapshot) receive(JSONObject("""{
                "event":"runtime.snapshot","data":{"process_id":11,"windows":[{"id":1,"tabs":[
                {"label":"Project","panes":[{"id":2,"title":"Shell","task_state":"idle"}]}]}]}}
            """))
        }
        override fun close() { closed = true }
    }

    @Test fun readerStatusRejectsResponseFromReplacedAgentAndDoesNotEnableInput() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val link = Link()
        val repository = SessionRepository(ApplicationProvider.getApplicationContext(), loadSavedRelays = { emptyList() }) { link }
        fun snapshot(session: String) = JSONObject("""{"event":"runtime.snapshot","data":{"process_id":11,"windows":[
            {"id":1,"tabs":[{"panes":[{"id":2,"title":"Codex","task_state":"running",
            "agent":{"kind":"codex","session_id":"$session"}}]}]}]}}""")
        try {
            repository.foregroundChanged(true)
            repository.connectRelay(RelayProfile("wss://example.com", "status", "a".repeat(43), "PC"))
            awaitState(stage = "reader ready") { repository.desktops.value.singleOrNull()?.status == "ready" }
            link.receive(snapshot("first"))
            awaitState(stage = "reader first agent") { repository.desktops.value.single().panes.first().agent?.session == "first" }
            val desktop = repository.desktops.value.single()
            val target = ReaderTerminalTarget.capture(desktop, desktop.panes.first())!!
            val pending = CompletableDeferred<JSONObject>()
            link.intercept = { frame -> if (frame.getString("method") == "pane.read") { pending.complete(frame); true } else false }
            // Transport timeouts use real time while the test pumps Android's main looper.
            val read = async(Dispatchers.IO) { runCatching { repository.readerStatus(target) } }
            awaitState(stage = "reader pane.read request") { pending.isCompleted }
            link.receive(snapshot("second"))
            awaitState(stage = "reader replacement agent") { repository.desktops.value.single().panes.first().agent?.session == "second" }
            link.receive(JSONObject().put("id", pending.await().getString("id")).put("ok", true)
                .put("result", JSONObject().put("text", "Context 16% used")))
            assertEquals("conversation_identity_changed", (read.await().exceptionOrNull() as DesktopRpcFailure).code)
            assertTrue(link.methods.none { it in setOf("pane.send_key", "pane.prompt") })
        } finally { repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun readerStatusRemembersUnsupportedScreenWithoutChangingViewport(): Unit = runBlocking {
        val link = Link()
        val client = DesktopRuntimeClient(link, {}, {})
        link.intercept = { frame ->
            if (frame.optString("method") == "pane.read" && frame.getJSONObject("params").has("screen")) {
                link.receive(JSONObject().put("id", frame.getString("id")).put("ok", false)
                    .put("error", JSONObject().put("code", "invalid_params")))
                true
            } else false
        }
        try {
            client.connect(false)
            val params = JSONObject().put("window_id", 1).put("pane_id", 2).put("lines", 40)
            repeat(2) { client.readPaneStatus(params) }
            val reads = link.requests.filter { it.optString("method") == "pane.read" }.map { it.getJSONObject("params") }
            assertEquals(3, reads.size)
            assertEquals(1, reads.count { it.optBoolean("screen") })
            assertTrue(reads.all { it.getInt("lines") == 40 && !it.has("screen_viewport") && !it.has("screen_history") && !it.has("screen_since") })
        } finally { client.close() }
    }

    @Test fun readerTerminalInputRejectsSamePaneAfterAgentSessionReplacement() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val link = Link()
        val repository = SessionRepository(ApplicationProvider.getApplicationContext(), loadSavedRelays = { emptyList() }) { link }
        fun snapshot(session: String) = JSONObject("""{"event":"runtime.snapshot","data":{"process_id":11,"windows":[
            {"id":1,"tabs":[{"label":"Project","panes":[{"id":2,"title":"Codex","cwd":"D:/work",
            "task_state":"running","agent":{"kind":"codex","name":"Codex","session_id":"$session"}}]}]}]}}""")
        var input: DesktopTerminalInput? = null
        try {
            repository.foregroundChanged(true)
            repository.connectRelay(RelayProfile("wss://example.com", "pc", "a".repeat(43), "PC"))
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            link.receive(snapshot("first"))
            awaitState { repository.desktops.value.single().panes.single().agent?.session == "first" }
            val desktop = repository.desktops.value.single()
            val pane = desktop.panes.single()
            input = repository.desktopInput(desktop.id, pane, ReaderTerminalTarget.capture(desktop, pane))
            assertTrue(input.text("accepted"))
            runCurrent()
            awaitState { link.methods.count { it == "pane.prompt" } == 1 }
            link.receive(snapshot("replacement"))
            awaitState { repository.desktops.value.single().panes.single().agent?.session == "replacement" }
            assertFalse(input.text("must not reach replacement"))
            runCurrent()
            assertEquals(1, link.methods.count { it == "pane.prompt" })
        } finally { input?.close(); repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun readerInputWaitsForItsOwnFreshObservationAndDoesNotReuseCachedScreen() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val link = Link()
        val repository = SessionRepository(ApplicationProvider.getApplicationContext(), loadSavedRelays = { emptyList() }) { link }
        val pendingRead = CompletableDeferred<JSONObject>()
        link.intercept = { frame ->
            if (frame.optString("method") == "pane.read") { pendingRead.complete(JSONObject(frame.toString())); true } else false
        }
        var watcher: Job? = null
        var input: DesktopTerminalInput? = null
        try {
            repository.foregroundChanged(true)
            repository.connectRelay(RelayProfile("wss://example.com", "pc", "a".repeat(43), "PC"))
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            val desktop = repository.desktops.value.single()
            val pane = desktop.panes.single()
            repository.output.value = DesktopOutput("${desktop.id}:1:2", "Old approval", observation = "old")
            input = repository.desktopInput(desktop.id, pane, observation = "new")
            assertFalse(input.text("before refresh"))
            watcher = launch { repository.watchDesktop(desktop.id, pane, "new") }
            awaitState { pendingRead.isCompleted }
            assertEquals("", repository.output.value.text)
            assertNull(repository.output.value.observation)
            assertFalse(input.text("while awaiting first frame"))
            val frame = pendingRead.await()
            link.receive(JSONObject().put("id", frame.getString("id")).put("ok", true)
                .put("result", JSONObject().put("text", "Current terminal")))
            awaitState { repository.output.value.observation == "new" }
            assertEquals("Current terminal", repository.output.value.text)
            assertTrue(input.text("after fresh frame"))
            runCurrent()
            awaitState { link.methods.count { it == "pane.prompt" } == 1 }
            repository.leaveDesktopPane()
            assertNull(repository.output.value.observation)
            watcher.join()
            assertFalse(input.text("after leaving"))
        } finally { watcher?.cancel(); input?.close(); repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun readerGuardIsRecheckedInsideTheWriterLockWithoutDisconnectingOtherRequests(): Unit = runBlocking {
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val link = Link()
        val client = DesktopRuntimeClient(link, {}, {})
        val valid = java.util.concurrent.atomic.AtomicBoolean(true)
        link.intercept = { frame ->
            if (frame.optString("method") == "pane.prompt") {
                entered.countDown()
                check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
            }
            false
        }
        try {
            client.connect(true)
            val first = async(Dispatchers.Default) { client.dispatchInput("pane.prompt", JSONObject().put("text", "first")).await() }
            check(withContext(Dispatchers.IO) { entered.await(5, java.util.concurrent.TimeUnit.SECONDS) })
            val queued = async(Dispatchers.Default) {
                runCatching { client.dispatchInput("pane.send_key", JSONObject().put("key", "enter")) { valid.get() }.await() }
            }
            valid.set(false)
            release.countDown()
            first.await()
            assertTrue(queued.await().exceptionOrNull() is DesktopRpcFailure)
            assertFalse(link.methods.contains("pane.send_key"))
            assertFalse(link.closed)
            client.request("runtime.snapshot", JSONObject())
        } finally { release.countDown(); client.close() }
    }

    @Test fun negotiatedWheelReachesTheTransportAndRequestsTheControlledViewport() = runBlocking {
        val link = Link(scrollSupported = true)
        val client = DesktopRuntimeClient(link, {}, {})
        try {
            client.connect(true)
            assertTrue(client.terminalScrollSupported)
            client.dispatchInput("pane.scroll", JSONObject().put("window_id", 1).put("pane_id", 2)
                .put("lines", 3).put("column", 4).put("row", 5)).await()
            client.readPane(JSONObject().put("window_id", 1).put("pane_id", 2))
            val scroll = link.requests.single { it.getString("method") == "pane.scroll" }.getJSONObject("params")
            assertEquals(3, scroll.getInt("lines"))
            assertEquals(2, scroll.getInt("pane_id"))
            val read = link.requests.single { it.getString("method") == "pane.read" }.getJSONObject("params")
            assertTrue(read.getBoolean("screen"))
            assertTrue(read.getBoolean("screen_viewport"))
        } finally { client.close() }
    }

    @Test fun historyReaderNegotiatesReadOnlyPagesInsteadOfTheDesktopViewport() = runTest {
        val link = Link(scrollSupported = true, historySupported = true)
        val client = DesktopRuntimeClient(link, {}, {})
        try {
            client.connect(false)
            assertFalse(client.streamPane(JSONObject().put("window_id", 1).put("pane_id", 2)) { error("history is paged") })
            client.readPane(JSONObject().put("window_id", 1).put("pane_id", 2)
                .put("screen_history", JSONObject().put("start", 40).put("rows", 200)))
            val read = link.requests.single { it.getString("method") == "pane.read" }.getJSONObject("params")
            assertTrue(read.getBoolean("screen"))
            assertFalse(read.has("screen_viewport"))
            assertEquals(40L, read.getJSONObject("screen_history").getLong("start"))
            assertTrue(link.requests.none { it.getString("method") in setOf("pane.scroll", "pane.send_key", "pane.prompt") })
        } finally { client.close() }
    }

    private suspend fun TestScope.awaitState(attempts: Int = 200, stage: String = "expected state", condition: () -> Boolean) {
        repeat(attempts) {
            shadowOf(Looper.getMainLooper()).idle()
            runCurrent()
            if (condition()) return
            withContext(Dispatchers.IO) { delay(5) }
        }
        fail("repository did not reach $stage")
    }

    @Test fun openingHomeLoadsSavedComputerWithoutClickingItsRowOrSendingInput() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val profile = RelayProfile("wss://example.com", "pc", "a".repeat(43), "PC")
        val links = java.util.concurrent.CopyOnWriteArrayList<Link>()
        val repository = SessionRepository(ApplicationProvider.getApplicationContext(), loadSavedRelays = { listOf(profile) }) {
            Link().also(links::add)
        }
        try {
            repository.foregroundChanged(true)
            awaitState { repository.relays.value.size == 1 }
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            assertEquals("Shell", repository.desktops.value.single().panes.single().title)
            repository.foregroundChanged(false)
            repository.foregroundChanged(true)
            shadowOf(Looper.getMainLooper()).idle(); runCurrent()
            assertEquals("Returning to home must reuse the live subscription", 1, links.size)
            assertTrue(links.single().methods.none { it in setOf("pane.prompt", "pane.send_key", "tab.new") })
            repository.closeDesktop(repository.desktops.value.single().id)
            repository.foregroundChanged(false)
            repository.foregroundChanged(true)
            shadowOf(Looper.getMainLooper()).idle(); runCurrent()
            assertTrue("An explicitly closed computer must not reopen on resume", repository.desktops.value.isEmpty())
        } finally { repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun backgroundRetryNeverLaunchesFreshServiceAfterServiceOwnerIsGone() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = ApplicationProvider.getApplicationContext<io.github.kuddev.pebrel.mobile.PebrelApplication>()
        val links = mutableListOf<Link>()
        val repository = SessionRepository(app) { Link().also(links::add) }
        try {
            repository.foregroundChanged(true)
            repository.connectRelay(RelayProfile("wss://example.com", "pc", "a".repeat(43), "PC"))
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            repository.foregroundChanged(false)
            repository.backgroundActive.value = false
            while (shadowOf(app).nextStartedService != null) { }
            links.first().lost(java.io.IOException("owner was reclaimed"))
            awaitState { repository.desktops.value.single().status == "disconnected" }
            advanceTimeBy(501); runCurrent()
            awaitState { links.size == 2 }
            assertNull("Only Android may restart the sticky FGS while the app is hidden", shadowOf(app).nextStartedService)
        } finally { repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun slowPairingLoadAfterHomeCannotStartANewBackgroundConnection() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val loaded = java.util.concurrent.CountDownLatch(1)
        val profile = RelayProfile("wss://example.com", "pc", "a".repeat(43), "PC")
        val repository = SessionRepository(ApplicationProvider.getApplicationContext(), loadSavedRelays = {
            check(loaded.await(5, java.util.concurrent.TimeUnit.SECONDS)); listOf(profile)
        }) { Link() }
        try {
            repository.foregroundChanged(true)
            repository.foregroundChanged(false)
            loaded.countDown()
            awaitState { repository.savedRelaysLoaded.value }
            assertTrue("A hidden Activity cannot launch a fresh foreground service", repository.desktops.value.isEmpty())
            repository.foregroundChanged(true)
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
        } finally { loaded.countDown(); repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun slowTailnetRouteTimesOutAndFallsBackInsteadOfStayingConnecting() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        fun route(mode: String) = RelayProfile(if (mode == "lan") "wss://100.64.0.1:4000" else "wss://relay.example.com",
            mode, "a".repeat(43), "PC", "sha256/${"a".repeat(43)}=", mode,
            SecureRelayProfile("b".repeat(43), "grant-$mode", "c".repeat(43), false))
        val profile = RelayProfile.latestByComputer(listOf(route("lan"), route("relay"))).single()
        val modes = java.util.concurrent.CopyOnWriteArrayList<String>()
        val repository = SessionRepository(ApplicationProvider.getApplicationContext(), loadSavedRelays = { listOf(profile) }) {
            modes += it.mode
            Link(stallOpen = it.mode == "lan")
        }
        try {
            repository.foregroundChanged(true)
            awaitState(1500) { repository.desktops.value.singleOrNull()?.status == "ready" }
            assertEquals(listOf("lan", "relay"), modes)
            assertEquals("Relay", repository.desktops.value.single().transport)
        } finally { repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun tailnetBecomingReadyRetriesSavedComputerWithoutWaitingForBackgroundBackoff() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val links = mutableListOf<Link>()
        val profile = RelayProfile("wss://100.64.0.1", "pc", "a".repeat(43), "PC")
        var networkReady = false
        val repository = SessionRepository(ApplicationProvider.getApplicationContext(), loadSavedRelays = { listOf(profile) }) {
            Link(failure = if (networkReady) null else DesktopFailureKind.NETWORK).also(links::add)
        }
        try {
            repository.foregroundChanged(true)
            awaitState { repository.desktops.value.singleOrNull()?.status == "disconnected" }
            networkReady = true
            repository.tailnetReady()
            advanceTimeBy(2); runCurrent()
            awaitState { repository.desktops.value.single().status == "ready" }
            assertEquals(2, links.size)
            assertTrue(links.first().closed)
        } finally { repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun pairedLanAndRelaySurviveReconnectAndFallbackKeepsTheWorkspace() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val links = mutableListOf<Link>()
        val modes = mutableListOf<String>()
        var lanFailure: DesktopFailureKind? = null
        val repository = SessionRepository(ApplicationProvider.getApplicationContext()) { profile ->
            modes += profile.mode
            Link(failure = if (profile.mode == "lan") lanFailure else null).also(links::add)
        }
        fun profile(mode: String) = RelayProfile(if (mode == "lan") "wss://192.0.2.1:4000" else "wss://relay.example.com",
            mode, "a".repeat(43), "PC", "sha256/${"a".repeat(43)}=", mode,
            SecureRelayProfile("b".repeat(43), "grant-$mode", "c".repeat(43), false))
        try {
            repository.foregroundChanged(true)
            val id = repository.connectRelay(profile("relay"))
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            assertEquals(id, repository.connectRelay(profile("lan")))
            awaitState { links.size == 2 && repository.desktops.value.single().status == "ready" }
            assertEquals(listOf("lan", "relay"), repository.relays.value.single().connectionRoutes().map { it.mode })
            repository.setDraft("$id:1:2", "unsent draft")
            lanFailure = DesktopFailureKind.NETWORK
            links.last().lost(java.io.IOException("LAN unavailable"))
            awaitState { repository.desktops.value.single().status == "disconnected" }
            advanceTimeBy(501); runCurrent()
            awaitState { links.size == 4 && repository.desktops.value.single().status == "ready" }
            assertEquals(listOf("relay", "lan", "lan", "relay"), modes)
            assertEquals(id, repository.desktops.value.single().id)
            assertEquals("Relay", repository.desktops.value.single().transport)
            assertEquals("unsent draft", repository.drafts.value["$id:1:2"])
            assertEquals(2, repository.relays.value.single().connectionRoutes().size)
            assertTrue(links[2].closed)
            assertTrue(links.flatMap { it.methods }.none { it == "pane.send_text" })

            // A later explicit connection retries LAN first and stops on a trust failure.
            repository.closeDesktop(id)
            lanFailure = DesktopFailureKind.CERTIFICATE_CHANGED
            assertEquals(id, repository.connectRelay(repository.relays.value.single()))
            awaitState { repository.desktops.value.single().failure == DesktopFailureKind.CERTIFICATE_CHANGED }
            advanceTimeBy(60_000); runCurrent()
            assertEquals(listOf("relay", "lan", "lan", "relay", "lan"), modes)
            assertEquals(2, repository.relays.value.single().connectionRoutes().size)
        } finally { repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun backgroundRecoveryKeepsComputerPaneServiceAndDraftAndDoesNotReplayInput() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val links = mutableListOf<Link>()
        val repository = SessionRepository(ApplicationProvider.getApplicationContext()) { Link().also(links::add) }
        try {
            repository.foregroundChanged(true)
            val id = repository.connectRelay(RelayProfile("wss://example.com", "pc", "a".repeat(43), "PC"))
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            val first = repository.desktops.value.single()
            val target = "$id:1:2"
            repository.setDraft(target, "unsent draft")
            repository.foregroundChanged(false)
            links.first().lost(java.io.IOException("network gone"))
            awaitState { repository.desktops.value.single().status == "disconnected" }
            assertTrue(repository.desktops.value.single().keepsSessionService())
            assertEquals(first.panes, repository.desktops.value.single().panes)
            advanceTimeBy(501); runCurrent()
            awaitState { repository.desktops.value.single().status == "ready" && links.size == 2 }
            val recovered = repository.desktops.value.single()
            assertEquals(id, recovered.id)
            assertEquals(first.panes, recovered.panes)
            assertEquals(first.connectionGeneration + 1, recovered.connectionGeneration)
            assertEquals("unsent draft", repository.drafts.value[target])
            links.first().lost(DesktopConnectionFailure(DesktopFailureKind.AUTHENTICATION))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("ready", repository.desktops.value.single().status)
            assertTrue(links.all { link -> link.methods.none { it in setOf("pane.prompt", "pane.send_key") } })
            repository.closeDesktop(id)
            advanceTimeBy(60_000); runCurrent()
            assertTrue(repository.desktops.value.isEmpty())
            assertEquals(2, links.size)
        } finally { repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun networkChangeReplacesAnApparentlyLiveSocketWithoutReplayingInput() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val links = mutableListOf<Link>()
        val repository = SessionRepository(ApplicationProvider.getApplicationContext()) { Link().also(links::add) }
        try {
            repository.foregroundChanged(true)
            val id = repository.connectRelay(RelayProfile("wss://example.com", "pc", "a".repeat(43), "PC"))
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            val first = repository.desktops.value.single()
            repository.setDraft("$id:1:2", "unsent")
            repository.networkChanged()
            advanceTimeBy(1); runCurrent()
            awaitState { links.size == 2 && links.first().closed && repository.desktops.value.single().status == "ready" }
            assertEquals(first.connectionGeneration + 1, repository.desktops.value.single().connectionGeneration)
            assertEquals("unsent", repository.drafts.value["$id:1:2"])
            assertTrue(links.all { link -> link.methods.none { it in setOf("pane.prompt", "pane.send_key") } })
            repository.foregroundChanged(false)
            repository.networkChanged()
            advanceTimeBy(1); runCurrent()
            awaitState { links.size == 3 && repository.desktops.value.single().status == "ready" }
        } finally { repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun successfulComputerWithChangedCertificateRequiresUserAction() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val links = mutableListOf<Link>()
        val repository = SessionRepository(ApplicationProvider.getApplicationContext()) { Link().also(links::add) }
        try {
            repository.foregroundChanged(true)
            repository.connectRelay(RelayProfile("wss://example.com", "pc", "a".repeat(43), "PC"))
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            links.first().lost(DesktopConnectionFailure(DesktopFailureKind.CERTIFICATE_CHANGED))
            awaitState { repository.desktops.value.single().status == "disconnected" }
            repository.networkChanged()
            repository.foregroundChanged(false)
            repository.foregroundChanged(true)
            advanceTimeBy(60_000); runCurrent()
            assertEquals(1, links.size)
            assertEquals(DesktopFailureKind.CERTIFICATE_CHANGED, repository.desktops.value.single().failure)
            assertFalse(repository.desktops.value.single().keepsSessionService())
        } finally { repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun piCompletionAfterBackgroundRecoveryNotifiesOnceAndHonorsDesktopMute() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val notifications = context.getSystemService(android.app.NotificationManager::class.java)
        notifications.cancelAll()
        val links = mutableListOf<Link>()
        val repository = SessionRepository(context) { Link().also(links::add) }
        fun snapshot(sequence: Int, state: String, enabled: Boolean = true) = JSONObject("""{
            "event":"runtime.snapshot","data":{"process_id":11,"mobile_policy":{"notifications":$enabled},
            "windows":[{"id":1,"tabs":[{"label":"Pi work","panes":[{"id":2,"title":"Pi",
            "task_state":"$state","state_change_seq":$sequence,
            "agent":{"kind":"pi","display_name":"Pi","session_id":"native"}}]}]}]}}
        """)
        try {
            repository.foregroundChanged(true)
            repository.connectRelay(RelayProfile("wss://example.com", "pc", "a".repeat(43), "PC"))
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            links.first().receive(snapshot(1, "running"))
            awaitState { repository.desktops.value.single().panes.single().state == "running" }
            repository.foregroundChanged(false)
            links.first().lost(java.io.IOException("VPN changed"))
            awaitState { repository.desktops.value.single().status == "disconnected" }
            assertTrue(repository.desktops.value.single().keepsSessionService())
            advanceTimeBy(501); runCurrent()
            awaitState { links.size == 2 && repository.desktops.value.single().status == "ready" }
            links.last().receive(snapshot(2, "finished"))
            awaitState { notifications.activeNotifications.any { it.id == 2 } }
            val notice = notifications.activeNotifications.single { it.id == 2 }
            assertEquals("tasks", notice.notification.channelId)
            assertNotNull(notice.notification.contentIntent)
            notifications.cancelAll()
            links.last().receive(snapshot(2, "finished"))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(notifications.activeNotifications.isEmpty())
            links.last().receive(snapshot(3, "finished", false))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(notifications.activeNotifications.isEmpty())
        } finally { repository.closeAll(); notifications.cancelAll(); Dispatchers.resetMain() }
    }

    @Test fun scanningTheSameComputerAgainReusesItsWorkspaceAndSavedRecord() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val links = mutableListOf<Link>()
        val repository = SessionRepository(ApplicationProvider.getApplicationContext()) { Link().also(links::add) }
        fun profile(address: String, room: String) = RelayProfile(address, room, "a".repeat(43), "PC",
            "sha256/${"a".repeat(43)}=", "lan", SecureRelayProfile("b".repeat(43), "grant", "c".repeat(43), false))
        try {
            val original = profile("wss://192.0.2.1:4000", "old-room")
            val id = repository.connectRelay(original)
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            val first = repository.desktops.value.single()
            repository.setDraft("$id:1:2", "draft stays with the computer")
            links.first().lost(java.io.IOException("network gone"))
            awaitState { repository.desktops.value.single().status == "disconnected" }
            val replacement = profile("wss://192.0.2.2:5000", "new-room")
            assertEquals(id, repository.connectRelay(replacement))
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" && links.size == 2 }
            assertEquals(first.connectionGeneration + 1, repository.desktops.value.single().connectionGeneration)
            assertEquals("draft stays with the computer", repository.drafts.value["$id:1:2"])
            assertSame(replacement, repository.relays.value.single())
            links.first().lost(DesktopConnectionFailure(DesktopFailureKind.AUTHENTICATION))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("ready", repository.desktops.value.single().status)
            repository.closeDesktop(id)
            assertEquals(id, repository.restoreDesktop("relay:${repository.relays.value.single().legacyId}"))
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" && links.size == 3 }
            assertEquals(1, repository.relays.value.size)
        } finally { repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun aNewInvitationReplacesAStalledLinkWithoutOverwritingSavedCredentials() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val links = mutableListOf<Link>()
        val repository = SessionRepository(ApplicationProvider.getApplicationContext()) {
            Link(autoSnapshot = links.isEmpty()).also(links::add)
        }
        fun profile(room: String) = RelayProfile("wss://example.com", room, "a".repeat(43), "PC",
            "sha256/${"a".repeat(43)}=", "relay", SecureRelayProfile("b".repeat(43), "grant-$room", "c".repeat(43), false))
        try {
            val saved = profile("saved")
            val id = repository.connectRelay(saved)
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            repository.setDraft("$id:1:2", "keep me")
            links.first().lost(java.io.IOException("offline"))
            awaitState { repository.desktops.value.single().status == "disconnected" }
            repository.connectRelay(profile("stalled"))
            awaitState { links[1].methods.contains("events.subscribe") }
            assertEquals(id, repository.connectRelay(profile("stalled")))
            assertEquals(2, links.size)
            assertEquals(id, repository.connectRelay(profile("replacement")))
            awaitState { links[2].methods.contains("events.subscribe") && links[1].closed }
            assertSame(saved, repository.relays.value.single())
            links[1].receive(JSONObject("""{"event":"runtime.snapshot","data":{"process_id":99,"windows":[]}}"""))
            links[1].lost(DesktopConnectionFailure(DesktopFailureKind.AUTHENTICATION))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("connecting", repository.desktops.value.single().status)
            assertEquals(11L, repository.desktops.value.single().runtimeProcess)
            links[2].lost(DesktopConnectionFailure(DesktopFailureKind.AUTHENTICATION))
            awaitState { repository.desktops.value.single().status == "disconnected" }
            assertSame(saved, repository.relays.value.single())
            assertEquals("keep me", repository.drafts.value["$id:1:2"])
        } finally { repository.closeAll(); Dispatchers.resetMain() }
    }

    @Test fun lanDiscoveryKeepsTheComputerAndSavesTheAddressOnlyAfterAnAuthenticatedSnapshot() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val links = mutableListOf<Link>()
        val repository = SessionRepository(ApplicationProvider.getApplicationContext()) {
            Link(autoSnapshot = links.isEmpty()).also(links::add)
        }
        val pin = "sha256/${"a".repeat(43)}="
        val original = RelayProfile("wss://192.0.2.1:4000", "room", "a".repeat(43), "PC", pin, "lan",
            SecureRelayProfile("d".repeat(43), "device-grant", "c".repeat(43), false))
        val moved = PairingComputer("same-computer", "Untrusted advertised name", "https://192.0.2.2:4000".toHttpUrl(), pin)
        try {
            repository.foregroundChanged(true)
            val id = repository.connectRelay(original)
            awaitState { repository.desktops.value.singleOrNull()?.status == "ready" }
            repository.setDraft("$id:1:2", "unsent")
            links.first().lost(java.io.IOException("network changed"))
            awaitState { repository.desktops.value.single().status == "disconnected" }
            repository.recoverLanComputers(listOf(moved.copy(pin = "sha256/${"b".repeat(43)}=")))
            assertEquals(1, links.size)
            repository.recoverLanComputers(listOf(moved))
            awaitState { links.size == 2 && links[1].methods.contains("events.subscribe") }
            assertEquals(id, repository.desktops.value.single().id)
            assertSame(original, repository.relays.value.single())
            assertEquals("unsent", repository.drafts.value["$id:1:2"])

            links[1].receive(JSONObject("""{"event":"runtime.snapshot","data":{"process_id":11,"windows":[]}}"""))
            awaitState { repository.desktops.value.single().status == "ready" }
            val saved = repository.relays.value.single()
            assertEquals("wss://192.0.2.2:4000", saved.url)
            assertEquals(original.id, saved.id)
            assertEquals(original.name, saved.name)
            assertEquals(original.token, saved.token)
            assertSame(original.secure, saved.secure)
            assertTrue(links.all { link -> link.methods.none { it in setOf("pane.prompt", "pane.send_key") } })
            links.first().lost(DesktopConnectionFailure(DesktopFailureKind.AUTHENTICATION))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("ready", repository.desktops.value.single().status)

            repository.foregroundChanged(false)
            links[1].lost(java.io.IOException("offline"))
            awaitState { repository.desktops.value.single().status == "disconnected" }
            repository.recoverLanComputers(listOf(moved.copy(address = "https://192.0.2.3:4000".toHttpUrl())))
            assertEquals(2, links.size)
            repository.closeDesktop(id)
            repository.foregroundChanged(true)
            repository.recoverLanComputers(listOf(moved))
            assertTrue(repository.desktops.value.isEmpty())
        } finally { repository.foregroundChanged(false); repository.closeAll(); Dispatchers.resetMain() }
    }
}
