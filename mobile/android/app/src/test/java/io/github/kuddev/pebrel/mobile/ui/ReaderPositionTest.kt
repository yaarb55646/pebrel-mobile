package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.test.junit4.StateRestorationTester
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w390dp-h844dp-mdpi")
class ReaderPositionTest {
    @get:Rule val compose = createComposeRule()
    private val repository = SessionRepository(ApplicationProvider.getApplicationContext())
    private class Source(extra: Boolean = false) : ConversationSource {
        override val state = MutableStateFlow(ConversationPage(ConversationIdentity("codex", "same", 1),
            loaded = true, state = "finished", messages = (0..50).flatMap { index -> listOf(
                ConversationMessage("u$index", "user", "Question $index", null, null, true, false),
                ConversationMessage("a$index", "assistant", "Answer $index", null, null, true, false)) } +
                if (extra) listOf(ConversationMessage("new", "assistant", "New response", null, null, true, false)) else emptyList()))
        override suspend fun refresh(older: Boolean) = false
        override suspend fun send(text: String) = Unit
        override suspend fun choose(prompt: ConversationPrompt, index: Int) = Unit
        override suspend fun key(key: String) = Unit
    }
    @After fun close() = repository.closeAll()

    @Test fun reconnectingSameConversationDoesNotMoveHistoryToLatest() {
        var source by mutableStateOf<ConversationSource>(Source())
        compose.setContent { MaterialTheme {
            ConversationView(source, ConversationHost("Position", "Codex", true, true, "ready", "same-reader"),
                repository, {}, {})
        } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Question 50").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("conversation-timeline").performScrollToNode(hasText("Question 10"))
        compose.onNodeWithText("Question 10").assertIsDisplayed()
        compose.runOnIdle { source = Source(extra = true) }
        compose.waitForIdle()
        compose.onNodeWithText("Question 10").assertIsDisplayed()
    }

    @Test fun briefBackgroundAndSavedStateRestoreKeepTheHistoryAnchor() {
        val source = Source()
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle = registry
        }
        owner.registry.currentState = Lifecycle.State.RESUMED
        val restoration = StateRestorationTester(compose)
        restoration.setContent { CompositionLocalProvider(LocalLifecycleOwner provides owner) { MaterialTheme {
            ConversationView(source, ConversationHost("Position", "Codex", true, true, "ready", "background-reader"),
                repository, {}, {})
        } } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Question 50").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("conversation-timeline").performScrollToNode(hasText("Question 10"))
        compose.runOnIdle { owner.registry.currentState = Lifecycle.State.CREATED }
        compose.runOnIdle { owner.registry.currentState = Lifecycle.State.RESUMED }
        compose.onNodeWithText("Question 10").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        // Timeline parsing runs on Dispatchers.Default, outside Compose's idling
        // resource. Await the restored row itself without scrolling it into view.
        compose.waitUntil(5000) {
            runCatching { compose.onNodeWithText("Question 10").assertIsDisplayed() }.isSuccess
        }
        compose.onNodeWithText("Question 10").assertIsDisplayed()
    }

    @Test fun leavingAndReopeningSameReaderKeepsTheReadMessage() {
        var shown by mutableStateOf(true)
        val source = Source()
        compose.setContent { MaterialTheme { if (shown) {
            ConversationView(source, ConversationHost("Position", "Codex", true, true, "ready", "return-reader"),
                repository, {}, {})
        } } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Question 50").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("conversation-timeline").performScrollToNode(hasText("Question 10"))
        compose.onNodeWithText("Question 10").assertIsDisplayed()
        compose.runOnIdle { shown = false }
        compose.runOnIdle { shown = true }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Question 10").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Question 10").assertIsDisplayed()
    }
}
