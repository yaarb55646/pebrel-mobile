package io.github.kuddev.pebrel.mobile.ui

import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.PebrelApplication
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.*
import io.github.kuddev.pebrel.terminal.TerminalFrame
import io.github.kuddev.pebrel.terminal.TerminalRow
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w400dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalControlsTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<PebrelApplication>()
    private val repository = SessionRepository(context)
    @After fun close() { repository.closeAll() }

    @Test fun modeGuideUsesTheObservedCapabilityAndDoesNotGuessUnknownCommands() {
        var kind by mutableStateOf("claude")
        var applicationScroll by mutableStateOf<Boolean?>(false)
        compose.setContent { MaterialTheme { TerminalModeGuide(kind, applicationScroll) {} } }
        compose.onNodeWithText(context.getString(R.string.terminal_mode_local_ready)).assertIsDisplayed()
        compose.onNodeWithText("/tui classic").assertIsDisplayed()
        compose.onNodeWithTag("terminal-mode-command-copy").performClick()
        compose.runOnIdle { kind = "codex"; applicationScroll = true }
        compose.onNodeWithText(context.getString(R.string.terminal_mode_fullscreen)).assertIsDisplayed()
        compose.onNodeWithText("codex --no-alt-screen").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.reader_copied)).assertDoesNotExist()
        compose.runOnIdle { kind = "pi"; applicationScroll = null }
        compose.onNodeWithText(context.getString(R.string.terminal_mode_unknown)).assertIsDisplayed()
        compose.onNodeWithText("pi --tui-mode regular").assertIsDisplayed()
        compose.runOnIdle { kind = "unrecognized" }
        compose.onNodeWithText(context.getString(R.string.terminal_mode_other)).assertIsDisplayed()
        compose.onNodeWithTag("terminal-mode-command-copy").assertDoesNotExist()
    }

    @Test fun modeGuidanceCanBeOpenedAndCopiedWithoutEnablingTerminalInput() {
        val pane = DesktopPane(1, 2, "Pi", "D:/work", "", "idle", 0,
            agent = DesktopAgent("pi", "Pi", "native"))
        val desktop = DesktopWorkspace("pc", HostProfile("host", "PC", "192.0.2.1", user = "user"),
            panes = listOf(pane), runtimeProcess = 11)
        compose.setContent { MaterialTheme { DesktopTerminalScreen(desktop, pane, repository, {}, {}) } }
        compose.onNodeWithContentDescription(context.getString(R.string.more_actions)).performClick()
        compose.onNodeWithTag("terminal-mode-guide").performClick()
        compose.onNodeWithText("pi --tui-mode regular").assertIsDisplayed()
        compose.onNodeWithTag("terminal-mode-command-copy").performClick()
        compose.runOnIdle {
            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
            assertEquals("pi --tui-mode regular", clipboard.primaryClip!!.getItemAt(0).text.toString())
            assertFalse(repository.desktops.value.any { it.allowInput })
        }
        compose.onNodeWithText(context.getString(R.string.reader_copied)).assertIsDisplayed()
    }

    @Test fun desktopScrollActionsDoNotOccupyTheTerminalUntilTheMenuIsOpened() {
        val pane = DesktopPane(1, 2, "Terminal", "D:/work", "", "idle", 0,
            agent = DesktopAgent("pi", "Pi", "native"))
        val desktop = DesktopWorkspace("pc", HostProfile("host", "PC", "192.0.2.1", user = "user"),
            panes = listOf(pane), runtimeProcess = 11)
        compose.setContent { MaterialTheme { DesktopTerminalScreen(desktop, pane, repository, {}, {}) } }
        compose.onNodeWithTag("terminal-browse").assertDoesNotExist()
        compose.onNodeWithTag("terminal-control").assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.more_actions)).performClick()
        compose.onNodeWithTag("terminal-browse").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("terminal-browse").performClick()
        compose.onNodeWithTag("terminal-browse").assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.composer_mode_edit)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.composer_tools)).performClick()
        compose.onNodeWithText(context.getString(R.string.composer_focus)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.more_actions)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.terminal_scroll_options)).performClick()
        compose.onNodeWithTag("terminal-browse").assertIsDisplayed().performClick()
    }

    @Test fun actualControlsSeparateBrowsingFromRemoteInputAndExposeHistoryRetry() {
        var remote by mutableStateOf(false)
        var permitted by mutableStateOf(true)
        var failed by mutableStateOf(false)
        var applicationScroll by mutableStateOf(true)
        var retries = 0
        compose.setContent { MaterialTheme {
            Column {
                TerminalHeader("Terminal", "PC", "ready", {}, {}, extraMenuItems = { dismiss ->
                    TerminalScrollMenuItems(remote, permitted, applicationScroll, true, { remote = it }, dismiss, failed, { retries++ })
                })
                Box(Modifier.weight(1f).fillMaxWidth().testTag("history-area")) {
                    TerminalHistoryFeedback(remote, false, failed, { remote = false }, { retries++ }, {})
                }
            }
        } }
        val initialArea = compose.onNodeWithTag("history-area").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("terminal-browse").assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.more_actions)).performClick()
        compose.onNodeWithTag("terminal-browse").assertIsSelected()
        compose.onNodeWithTag("terminal-control").performClick()
        compose.onNodeWithTag("terminal-control").assertDoesNotExist()
        compose.onNodeWithTag("terminal-remote-active").assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.more_actions)).performClick()
        compose.onNodeWithTag("terminal-control").assertIsSelected()
        compose.onNodeWithText(context.getString(R.string.terminal_scroll_remote_hint)).assertIsDisplayed()
        compose.onNodeWithTag("terminal-browse").performClick()
        compose.onNodeWithTag("terminal-remote-active").assertDoesNotExist()
        compose.runOnIdle { permitted = false; failed = true }
        compose.onNodeWithContentDescription(context.getString(R.string.more_actions)).performClick()
        compose.onNodeWithTag("terminal-control").assertIsNotEnabled()
        compose.onNodeWithTag("terminal-browse").performClick()
        compose.onNodeWithTag("terminal-history-retry").performClick()
        compose.runOnIdle { assertEquals(1, retries); assertFalse(remote) }
        assertEquals(initialArea, compose.onNodeWithTag("history-area").fetchSemanticsNode().boundsInRoot)
        compose.runOnIdle { applicationScroll = false; failed = false }
        compose.onNodeWithContentDescription(context.getString(R.string.more_actions)).performClick()
        compose.onNodeWithTag("terminal-browse").assertIsSelected()
        compose.onNodeWithTag("terminal-control").assertDoesNotExist()
    }

    @Test fun embeddedTerminalHasOneShortcutToolbarAndOneEditor() {
        val pane = DesktopPane(1, 2, "Same live terminal", "D:/work", "", "idle", 0,
            agent = DesktopAgent("codex", "Codex", "native"))
        val desktop = DesktopWorkspace("pc", HostProfile("host", "PC", "192.0.2.1", user = "user"),
            panes = listOf(pane), runtimeProcess = 11)
        val target = ReaderTerminalTarget.capture(desktop, pane)!!
        compose.setContent { MaterialTheme { DesktopTerminalScreen(desktop, pane, repository, {}, {}, readerTarget = target) } }
        compose.onAllNodesWithText("Shift+←").assertCountEquals(1)
        compose.onNodeWithText("Same live terminal").assertDoesNotExist()
        compose.onNodeWithTag("composer-direct").assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.composer_mode_edit)).performClick()
        compose.onNodeWithTag("composer-direct").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        compose.onNodeWithTag("composer-editor").assertIsDisplayed()
    }

    @Test fun embeddedChromeKeepsPhoneColorsWhileTheTerminalFrameRemainsIntact() {
        val frame = TerminalFrame(arrayOf(TerminalRow("color", IntArray(30))),
            intArrayOf(5, 1, 0, 0, 0, 0xff182530.toInt(), -1, 2, -1, 0xffff0000.toInt()))
        val phone = lightColorScheme(background = Color.White, surface = Color.White, onSurface = Color.Black)
        var seen: ColorScheme? = null
        compose.setContent { MaterialTheme(colorScheme = phone) {
            DesktopTerminalTheme(frame, usePhoneTheme = true) { seen = MaterialTheme.colorScheme; Text("phone controls") }
        } }
        compose.runOnIdle {
            assertEquals(Color.White, seen!!.surface)
            assertEquals(Color.Black, seen!!.onSurface)
            assertEquals(0xff182530.toInt(), frame.background)
        }
    }

    @Test @Config(sdk = [35]) fun readerDialogKeepsInputAboveImeWithoutMovingTheHeaderUnderStatusBar() {
        lateinit var view: View
        compose.setContent { MaterialTheme { ReaderDialog({}) {
            view = LocalView.current
            Text("Session controls", Modifier.height(48.dp).fillMaxWidth().testTag("panel-header"))
            Box(Modifier.weight(1f).fillMaxWidth().testTag("panel-terminal"))
            TextField("draft", {}, modifier = Modifier.fillMaxWidth().height(100.dp).testTag("panel-input"))
        } } }
        compose.waitForIdle()
        val initial = compose.onNodeWithTag("panel-input").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 24, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 24))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 280))
                .setVisible(WindowInsetsCompat.Type.ime(), true).build()
            ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        compose.waitForIdle()
        val header = compose.onNodeWithTag("panel-header").fetchSemanticsNode().boundsInRoot
        val input = compose.onNodeWithTag("panel-input").fetchSemanticsNode().boundsInRoot
        val terminal = compose.onNodeWithTag("panel-terminal").fetchSemanticsNode().boundsInRoot
        assertTrue("header must stay within the status-safe content", header.top >= 24f)
        assertEquals("IME must be reserved once, not twice", initial.bottom - 280f, input.bottom, 25f)
        assertEquals("no unexplained gap before the composer", terminal.bottom, input.top, 1f)
        compose.onNodeWithTag("panel-input").performClick()
        compose.runOnIdle {
            val window = (view.parent as DialogWindowProvider).window
            assertEquals(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING,
                window.attributes.softInputMode and android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST)
            save(view, "reader-dialog-ime")
        }
    }

    private fun save(view: View, name: String) {
        val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        val file = File("build/reports/terminal-next57/$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
