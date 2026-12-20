package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import io.github.kuddev.pebrel.mobile.connection.DesktopPane
import io.github.kuddev.pebrel.mobile.connection.HostProfile
import io.github.kuddev.pebrel.mobile.connection.RelayProfile
import io.github.kuddev.pebrel.mobile.session.DesktopWorkspace
import io.github.kuddev.pebrel.mobile.session.LocalSession
import org.junit.Assert.assertTrue
import io.github.kuddev.pebrel.terminal.SessionTransport
import io.github.kuddev.pebrel.terminal.TerminalCallbacks
import io.github.kuddev.pebrel.terminal.TerminalFrame
import io.github.kuddev.pebrel.terminal.TerminalRow
import io.github.kuddev.pebrel.terminal.TerminalSession
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w390dp-h844dp-mdpi")
class HomeSessionGalleryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun fullWidthLocalRowOpensFromThePadding() {
        val terminal = galleryTerminalFixture()
        var opened = ""
        try {
            compose.setContent { MaterialTheme { TestHomeScreen(
                sessions = listOf(LocalSession("local", "Build preview", "Local", terminal, "ready")),
                onSession = { opened = it },
            ) } }
            compose.onNodeWithText("Build preview").assertHeightIsAtLeast(70.dp).assertWidthIsAtLeast(340.dp)
                .performTouchInput { click(Offset(2f, height / 2f)) }
            compose.runOnIdle { assertEquals("local", opened) }
        } finally { terminal.finishIfRunning() }
    }

    @Test fun verticalListStacksRowsAndKeepsLaterSessionsReachable() {
        val terminal = galleryTerminalFixture()
        var opened = ""
        try {
            compose.setContent { MaterialTheme { TestHomeScreen(
                sessions = (1..14).map { LocalSession("session-$it", "Session $it", "Local", terminal, "ready") },
                onSession = { opened = it },
            ) } }
            val first = compose.onNodeWithText("Session 1").getUnclippedBoundsInRoot()
            val second = compose.onNodeWithText("Session 2").getUnclippedBoundsInRoot()
            assertEquals(first.left, second.left)
            assertEquals(first.right, second.right)
            assertTrue(first.bottom <= second.top)
            compose.onNodeWithTag("home-session-list").performScrollToNode(hasText("Session 14"))
            compose.onNodeWithText("Session 14").assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals("session-14", opened) }
        } finally { terminal.finishIfRunning() }
    }

    @Test fun longTitlesAndMissingPathsKeepTheSameRowHeightAtLargeFontScale() {
        val title = "Build preview for a workspace with a very long path and several active sessions"
        val computer = DesktopWorkspace(
            "desktop", HostProfile("host", "Computer", "localhost", 22, "user"),
            panes = listOf(
                DesktopPane(1, 1, title, "/project/docs", "pwsh", "idle", 1),
                DesktopPane(2, 1, "Shell", "", "pwsh", "running", 1),
            ), status = "ready", hasConnected = true,
        )
        compose.setContent { MaterialTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                TestHomeScreen(desktops = listOf(computer))
            }
        } }
        val long = compose.onNodeWithText(title).getUnclippedBoundsInRoot()
        val short = compose.onNodeWithText("Shell").getUnclippedBoundsInRoot()
        assertEquals("Each row reserves the same title, subtitle and path lines", short.bottom - short.top, long.bottom - long.top)
        assertEquals(short.right - short.left, long.right - long.left)
    }
}

@Composable
internal fun TestHomeScreen(
    sessions: List<LocalSession> = emptyList(),
    desktops: List<DesktopWorkspace> = emptyList(),
    relays: List<RelayProfile> = emptyList(),
    onSession: (String) -> Unit = {},
    onDesktop: (String) -> Unit = {},
    onRelay: (RelayProfile) -> Unit = {},
    onAddRelay: () -> Unit = {},
    onPane: (String, DesktopPane) -> Unit = { _, _ -> },
    onNewAgent: () -> Unit = {},
    onHosts: () -> Unit = {},
    onLocal: () -> Unit = {},
    onDeployRelay: () -> Unit = {},
) = HomeScreen(sessions, desktops, relays, onSession, onDesktop, onRelay, onAddRelay, onPane,
    onTab = { _, _ -> }, onNewAgent = onNewAgent, onHosts = onHosts, onLocal = onLocal, onDeployRelay = onDeployRelay)

/** A retained terminal frame, with no PTY, polling or native renderer started by the gallery. */
internal fun galleryTerminalFixture(): TerminalSession {
    val transport = object : SessionTransport {
        override fun open(columns: Int, rows: Int, cellWidth: Int, cellHeight: Int) = error("Unexpected open")
        override fun input(): java.io.InputStream = error("Unexpected read")
        override fun output(): java.io.OutputStream = error("Unexpected write")
        override fun resize(columns: Int, rows: Int, cellWidth: Int, cellHeight: Int) = error("Unexpected resize")
        override fun awaitExit() = 0
        override fun close() = Unit
    }
    val terminal = TerminalSession(transport, TerminalCallbacks())
    val rows = arrayOf<TerminalRow?>(
        TerminalRow("$ cargo test", intArrayOf()),
        TerminalRow("24 tests passed", intArrayOf()),
        TerminalRow("~/workspace $", intArrayOf()),
    )
    val frame = TerminalFrame(rows, intArrayOf(80, 3, 13, 2, 1, 0, 0xffffff, 0))
    TerminalSession::class.java.getDeclaredField("frame").apply { isAccessible = true }.set(terminal, frame)
    return terminal
}
