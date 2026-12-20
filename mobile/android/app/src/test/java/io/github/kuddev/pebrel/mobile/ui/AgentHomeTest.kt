package io.github.kuddev.pebrel.mobile.ui

import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.matchingReaderAgent
import io.github.kuddev.pebrel.mobile.readableAgent
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentHomeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun supportedReadersRequireSessionIdentityAndRejectReplacementPanes() {
        listOf("codex", "claude", "pi").forEach { kind ->
            val agent = DesktopAgent(kind, kind, "session")
            val pane = DesktopPane(1, 2, kind, "D:/demo", kind, "idle", 1, agent = agent)
            assertEquals(ConversationIdentity(kind, "session"), readableAgent(kind, "session"))
            assertEquals(ConversationIdentity(kind, "session"), matchingReaderAgent(pane, 3, 3, kind, "session"))
            assertNull(matchingReaderAgent(pane.copy(agent = agent.copy(session = "replacement")), 3, 3, kind, "session"))
            assertNull(matchingReaderAgent(pane, 4, 3, kind, "session"))
            assertNull(readableAgent(kind, null))
            assertNull(readableAgent(kind, " "))
        }
        assertNull(readableAgent("shell", "session"))
    }

    @Test fun createPanelDefaultsToNewTabAndRequiresExplicitSplitTarget() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val repository = SessionRepository(context)
        val pane = DesktopPane(1, 2, "Pi", "D:/demo", "pi", "idle", 1)
        val desktop = DesktopWorkspace("pc", HostProfile("pc", "PC", "localhost", 22, "user"),
            panes = listOf(pane), status = "ready", allowInput = true, hasConnected = true)
        compose.setContent { MaterialTheme { NewAgentSheet(listOf(desktop), repository, {}, {}, { _, _ -> }) } }
        compose.onNodeWithText(context.getString(R.string.agent_new_tab)).assertIsSelected()
        compose.onNodeWithText(context.getString(R.string.agent_directory)).performTextInput("D:/project")
        compose.onNodeWithText(context.getString(R.string.agent_start)).performScrollTo().assertIsEnabled()
        compose.runOnIdle {
            val view = checkNotNull(ShadowDialog.getLatestDialog().window).decorView
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val file = File("build/reports/mobile-next/create-agent.png")
            file.parentFile!!.mkdirs()
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
        compose.onNodeWithText(context.getString(R.string.agent_split)).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.agent_split)).assertIsSelected()
        compose.onNodeWithText(context.getString(R.string.agent_start)).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(context.getString(R.string.agent_split_target)).performScrollTo().performClick()
        compose.onNodeWithText("2 · Pi").performClick()
        compose.onNodeWithText(context.getString(R.string.agent_start)).performScrollTo().assertIsEnabled()
    }
    @Test fun splitPanesHaveStableIndependentCardsAcrossDesktopFocusChanges() {
        fun computer(focus: Int): DesktopWorkspace {
            val tabs = parseDesktopTabs(JSONObject("""{"windows":[{"id":1,"tabs":[{"index":0,"tab_id":"tab","label":"project","focused_pane_id":$focus,"panes":[{"id":2,"agent":{"kind":"pi","session_id":"a"}},{"id":3,"agent":{"kind":"claude","session_id":"b"}}]}]}]}"""))
            return DesktopWorkspace("pc", HostProfile("pc", "PC", "localhost", 22, "user"), hasConnected = true, tabs = tabs)
        }
        val a = sessionCards(emptyList(), listOf(computer(2)))
        val b = sessionCards(emptyList(), listOf(computer(3)))
        assertEquals(listOf(2L, 3L), a.map { it.pane!!.id })
        assertEquals(a.map { it.key }, b.map { it.key })
        assertEquals(listOf("pi", "claude"), b.map { it.pane!!.agent!!.kind })
    }

    @Test fun favoritesAndRecentPathsStayWithTheirComputer() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = AgentDirectories(context)
        store.used("pc-a", "D:/project")
        store.favorite("pc-a", "D:/project")
        assertTrue(store.recent("pc-b").isEmpty())
        assertTrue(store.favorites("pc-b").isEmpty())
        assertEquals(listOf("D:/project"), store.favorites("pc-a"))
        store.favorite("pc-a", "D:/project")
        assertTrue(store.favorites("pc-a").isEmpty())
    }
}
