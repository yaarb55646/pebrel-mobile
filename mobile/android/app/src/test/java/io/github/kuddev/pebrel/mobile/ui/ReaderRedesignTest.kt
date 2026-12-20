package io.github.kuddev.pebrel.mobile.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderRedesignTest {
    @get:Rule val compose = createComposeRule()
    private val repository = SessionRepository(ApplicationProvider.getApplicationContext())
    private var view: View? = null
    private val source = object : ConversationSource {
        override val state = MutableStateFlow(ConversationPage(ConversationIdentity("codex", "fixture", 1), loaded = true,
            state = "idle", canSend = true, messages = listOf(
                ConversationMessage("u", "user", "Please review the reader layout.", null, null, true, false),
                ConversationMessage("a", "assistant", "I checked the message layout and the tool alignment.", null, null, true, false),
                ConversationMessage("t", "tool", "{\"path\":\"ui/ConversationTimeline.kt\"}", "read", "File read successfully", true, false),
                ConversationMessage("b", "assistant", "Your messages and the assistant now have distinct headers.", null, null, true, false))))
        override suspend fun refresh(older: Boolean) = false
        override suspend fun send(text: String) = Unit
        override suspend fun choose(prompt: ConversationPrompt, index: Int) = Unit
        override suspend fun key(key: String) = Unit
    }
    @After fun close() = repository.closeAll()

    @Test fun searchAndTerminalRemainReachableFromOneHeader() {
        var terminal = 0
        compose.setContent { MaterialTheme {
            view = LocalView.current
            ConversationView(source, ConversationHost("Reader layout", "Codex", true, true, "idle", "fixture"), repository,
                { terminal++ }, {})
        } }
        compose.onNodeWithContentDescription("Search conversation").assertIsDisplayed()
        compose.onNodeWithContentDescription("More reading options").performClick()
        compose.onNodeWithText("Remote terminal").performClick()
        compose.runOnIdle { assertEquals(1, terminal) }
        compose.onNodeWithContentDescription("Search conversation").performClick()
        compose.onNodeWithTag("search-result:a").assertExists()
    }

    @Test fun disconnectedReaderKeepsSessionsAndPairingRepairInMenu() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        var sessions = 0
        var repaired = 0
        compose.setContent { MaterialTheme {
            ConversationView(source, ConversationHost("Pi reader", "Pi", false, false, "offline", "repair",
                onSessions = { sessions++ }, onRepairPairing = { repaired++ }), repository, {}, {})
        } }
        compose.onNodeWithContentDescription("More reading options").performClick()
        compose.onNodeWithText("Remote terminal").assertIsNotEnabled()
        compose.onNodeWithText(context.getString(io.github.kuddev.pebrel.mobile.R.string.all_sessions)).performClick()
        compose.onNodeWithContentDescription("More reading options").performClick()
        compose.onNodeWithText(context.getString(io.github.kuddev.pebrel.mobile.R.string.pi_reader_repair)).performClick()
        compose.runOnIdle { assertEquals(1, sessions); assertEquals(1, repaired) }
    }

    @Test fun readerKeepsUserAndAssistantIdentityAndExpandableProcess() {
        compose.setContent { MaterialTheme {
            view = LocalView.current
            ConversationView(source, ConversationHost("Reader layout", "Codex", true, true, "idle", "fixture-visual"), repository, {}, {})
        } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Your messages and the assistant now have distinct headers.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Me").assertExists()
        compose.onNodeWithText("Codex").assertExists()
        compose.onNodeWithText("View process", substring = true).performClick()
        compose.onNodeWithText("read", substring = false).assertExists()
        compose.onNodeWithText("read", substring = false).performClick()
        compose.onNodeWithText("File read successfully").assertExists()
        compose.runOnIdle {
            val root = checkNotNull(view)
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            val file = File("build/reports/reader-redesign/reader.png")
            file.parentFile!!.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
}
