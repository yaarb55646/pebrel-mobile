package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import android.content.ClipboardManager
import android.content.Intent

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-mdpi")
class ConversationSearchTest {
    @get:Rule val compose = createComposeRule()
    private val repository = SessionRepository(ApplicationProvider.getApplicationContext())
    private val source = object : ConversationSource {
        override val state = MutableStateFlow(ConversationPage(ConversationIdentity("codex", "session", 1),
            messages = listOf(ConversationMessage("1", "assistant", "Found the needle in the repository.", null, null, true, false)),
            loaded = true, state = "idle", canSend = true))
        override suspend fun refresh(older: Boolean) = false
        override suspend fun send(text: String) = Unit
        override suspend fun choose(prompt: ConversationPrompt, index: Int) = Unit
        override suspend fun key(key: String) = Unit
    }
    @After fun close() { repository.closeAll() }

    @Test fun changingSessionClosesSearchEvenWhenMessageIdsAreReused() {
        compose.setContent { MaterialTheme {
            ConversationView(source, ConversationHost("Test", "Codex", true, true, "idle", "replace-search"), repository, {}, {})
        } }
        compose.onNodeWithContentDescription("Search conversation").performClick()
        compose.onNodeWithTag("search-result:1").assertIsDisplayed()
        compose.runOnIdle {
            source.state.value = source.state.value.copy(identity = ConversationIdentity("codex", "replacement", 2),
                messages = listOf(ConversationMessage("1", "assistant", "Different session text", null, null, true, false)))
        }
        compose.onNodeWithContentDescription("Search loaded messages").assertDoesNotExist()
        compose.onNodeWithText("Different session text").assertIsDisplayed()
    }

    @Test fun controlsDoNotAdoptTheAgentThatReplacedTheReaderSession() {
        val pane = DesktopPane(1, 2, "Codex", "D:/work", "", "idle", 0,
            agent = DesktopAgent("codex", "Codex", "replacement"))
        val desktop = io.github.kuddev.pebrel.mobile.session.DesktopWorkspace("pc",
            HostProfile("pc", "PC", "100.64.0.1", user = "u"), listOf(pane), "ready", true)
        val actions = readerDesktopActions(desktop, pane, ConversationIdentity("codex", "original"))
        assertNull(actions.terminal)
        assertNull(actions.git)
    }

    @Test fun selectingThinkingSearchResultRevealsItsTextAgainAfterManualCollapse() {
        source.state.value = source.state.value.copy(messages = listOf(
            ConversationMessage("thinking", "thinking", "hidden reasoning needle", null, null, true, false)))
        compose.setContent { MaterialTheme {
            ConversationView(source, ConversationHost("Test", "Codex", true, true, "idle", "thinking-test"), repository, {}, {})
        } }
        repeat(2) { attempt ->
            compose.onNodeWithContentDescription("Search conversation").performClick()
            compose.onNodeWithTag("search-result:thinking").performClick()
            compose.onNodeWithText("hidden reasoning needle").assertIsDisplayed()
            if (attempt == 0) compose.onNodeWithText("Hide thinking").performClick()
        }
    }

    @Test fun copyAndShareContainOnlyTheChosenLoadedExcerpt() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        compose.setContent { MaterialTheme {
            ConversationView(source, ConversationHost("Test", "Codex", true, true, "idle", "copy-test"),
                repository, {}, {})
        } }
        compose.onNodeWithContentDescription("Search conversation").performClick()
        compose.onNodeWithText("Copy").performClick()
        compose.runOnIdle {
            assertEquals("Found the needle in the repository.", context.getSystemService(ClipboardManager::class.java)
                .primaryClip!!.getItemAt(0).text.toString())
        }
        compose.onNodeWithText("Share excerpt").performClick()
        compose.runOnIdle {
            val chooser = shadowOf(context).nextStartedActivity
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            assertEquals("Found the needle in the repository.", send.getStringExtra(Intent.EXTRA_TEXT))
        }
    }

    @Test fun revealingOneNestedMessagePreservesOtherCollapsedGroups() {
        fun tool(id: String) = ChatItem.Tool(id, ToolKind.Read, "read", "file", "{}", "same text", ToolState.Done, false)
        val first = ChatItem.Process("p1", listOf(ChatItem.Tools("t1", listOf(tool("a"), tool("b")))), emptySet())
        val other = ChatItem.Tools("t2", listOf(tool("c"), tool("d")))
        val result = revealConversationItem(listOf(first, other), "b")
        assertEquals(listOf("a", "b", "t2"), result.map { it.key })
        assertSame(other, result.last())
    }

    @Test fun searchUsesLiteralTextAndFiltersStructuredEvents() {
        val rows = listOf(
            ConversationMessage("a", "assistant", "literal [a] 中文", null, null, true, false),
            ConversationMessage("b", "tool", "{}", "Bash", "Failed 中文", true, false, error = true),
            ConversationMessage("c", "tool", "{\"questions\":[]}", "AskUserQuestion", null, false, false),
            ConversationMessage("d", "tool", "{\"file_path\":\"app.kt\"}", "Edit", "ok", true, false))
        assertEquals(listOf("a"), conversationSearch(rows, "[a]", ReaderSearchFilter.All).map { it.id })
        assertEquals(listOf("a", "b"), conversationSearch(rows, "中文", ReaderSearchFilter.All).map { it.id })
        assertEquals(listOf("b"), conversationSearch(rows, "", ReaderSearchFilter.Errors).map { it.id })
        assertEquals(listOf("c"), conversationSearch(rows, "", ReaderSearchFilter.Questions).map { it.id })
        assertEquals(listOf("d"), conversationSearch(rows, "", ReaderSearchFilter.Changes).map { it.id })
        assertTrue(conversationSearch(rows, "not present", ReaderSearchFilter.All).isEmpty())
    }

    @Test fun searchLoadedConversationAndReturnToTheOriginalMessage() {
        compose.setContent { MaterialTheme {
            ConversationView(source, ConversationHost("Test", "Codex", true, true, "idle", "search-test"),
                repository, {}, {})
        } }
        compose.onNodeWithContentDescription("Search conversation").performClick()
        compose.onNodeWithContentDescription("Search loaded messages").performTextInput("needle")
        compose.onNodeWithTag("search-result:1").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Search loaded messages").assertDoesNotExist()
        compose.onNodeWithTag("chat-row:1").assertIsDisplayed()
    }
}
