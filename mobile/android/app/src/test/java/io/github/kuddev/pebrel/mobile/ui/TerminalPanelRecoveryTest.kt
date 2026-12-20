package io.github.kuddev.pebrel.mobile.ui

import android.os.Looper
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.PebrelApplication
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.*
import io.github.kuddev.pebrel.terminal.TerminalViewport
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w400dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalPanelRecoveryTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<PebrelApplication>()
    private val link = Link()
    private val repository = SessionRepository(context, loadSavedRelays = { emptyList() }) { link }
    @After fun close() { repository.foregroundChanged(false); repository.closeAll() }

    private class Link : DesktopTransport {
        lateinit var receive: (JSONObject) -> Unit
        @Volatile var failed = true
        val requests = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        override suspend fun open(allowInput: Boolean, receive: (JSONObject) -> Unit, disconnected: (Throwable?) -> Unit) {
            this.receive = receive
            receive(JSONObject("""{"type":"mobile.ready","protocol":"pebrel.mobile.relay","version":1,
                "capabilities":{"input":true,"terminal_history":true,"terminal_scroll":true}}"""))
        }
        override fun send(frame: JSONObject) {
            requests += JSONObject(frame.toString())
            val method = frame.getString("method")
            if (method == "pane.read" && failed) {
                receive(JSONObject().put("id", frame.getString("id")).put("ok", false)
                    .put("error", JSONObject().put("code", "runtime_unavailable")))
            } else {
                val result = if (method == "pane.read") JSONObject("""{"text":"Current terminal","screen":{
                    "version":1,"columns":4,"rows":[[["r",1,-257,-258,0],["e",1,-257,-258,0],["a",1,-257,-258,0],["d",1,-257,-258,0]]],
                    "palette":[[256,15000804],[257,1976635],[258,15000804]],"cursor":[0,0,0],"wrapped":[false],
                    "history":{"first":0,"oldest":0,"end":1,"live_start":0,"live_rows":1,"application_scroll":true}}}""") else JSONObject()
                receive(JSONObject().put("id", frame.getString("id")).put("ok", true).put("result", result))
            }
            if (method == "events.subscribe") receive(JSONObject("""{"event":"runtime.snapshot","data":{
                "process_id":11,"windows":[{"id":1,"tabs":[{"panes":[{"id":2,"title":"Panel terminal","cwd":"D:/work",
                "task_state":"idle","agent":{"kind":"codex","session_id":"native"}}]}]}]}}"""))
        }
        override fun close() = Unit
    }

    @Test fun failedEmbeddedReadShowsRetryWithoutEnablingInputAndRecoversInPlace() {
        repository.setTerminalColors(IntArray(19) { 0xffeeeeee.toInt() })
        repository.foregroundChanged(true)
        repository.connectRelay(RelayProfile("wss://example.com", "panel", "a".repeat(43), "PC"))
        waitFor { repository.desktops.value.singleOrNull()?.status == "ready" }
        val desktop = repository.desktops.value.single()
        val pane = desktop.panes.single()
        val target = ReaderTerminalTarget.capture(desktop, pane)!!
        compose.setContent { MaterialTheme { ReaderTerminalPanel(target, repository) {} } }
        waitFor { repository.output.value.historyFailed }
        compose.onNodeWithText(context.getString(R.string.terminal_history_failed)).assertIsDisplayed()
        compose.onNodeWithTag("terminal-history-retry").assertIsDisplayed()
        assertNull(repository.output.value.observation)
        assertTrue(repository.output.value.readOwner.isNotBlank())
        compose.onNodeWithTag("terminal-history-dismiss").performClick()
        compose.onNodeWithText(context.getString(R.string.terminal_history_failed)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.terminal_scroll_options)).performClick()
        compose.onNodeWithText(context.getString(R.string.terminal_history_failed)).assertIsDisplayed()
        compose.onNodeWithTag("terminal-control").assertIsNotEnabled()
        compose.runOnIdle { link.failed = false }
        compose.onNodeWithTag("terminal-history-retry-menu").performClick()
        waitFor { repository.output.value.observation != null }
        compose.onNodeWithTag("terminal-history-retry").assertDoesNotExist()
        compose.onAllNodesWithText("Shift+←").assertCountEquals(1)
        compose.onNodeWithText("Panel terminal").assertDoesNotExist()
        compose.onNodeWithTag("terminal-browse").assertDoesNotExist()
        compose.onNodeWithTag("terminal-control").assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.terminal_scroll_options)).performClick()
        compose.onNodeWithTag("terminal-browse").assertIsSelected()
        compose.onNodeWithTag("terminal-control").assertIsEnabled().performClick()
        compose.onNodeWithTag("terminal-control").assertDoesNotExist()
        compose.onNodeWithTag("terminal-remote-active").assertIsDisplayed().performClick()
        compose.onNodeWithTag("terminal-remote-active").assertDoesNotExist()
        val owner = repository.output.value.readOwner
        compose.runOnIdle { repository.desktopViewport(desktop.id, pane, TerminalViewport(50, 69, false), "obsolete-owner") }
        assertEquals(owner, repository.output.value.readOwner)
        assertTrue(link.requests.none { it.getString("method") in setOf("pane.prompt", "pane.send_key", "pane.scroll") })
        compose.runOnIdle {
            val root = ShadowDialog.getLatestDialog().window!!.decorView
            val bitmap = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(bitmap))
            val file = File("build/reports/terminal-menu-20261205/embedded-panel.png")
            file.parentFile!!.mkdirs()
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }
}
