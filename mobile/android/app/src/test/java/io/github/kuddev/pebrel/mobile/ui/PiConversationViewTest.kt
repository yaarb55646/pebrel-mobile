package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w360dp-h800dp")
class PiConversationViewTest {
    @get:Rule val compose = createComposeRule()
    private class Source(page: ConversationPage) : ConversationSource {
        override val state = MutableStateFlow(page)
        val keys = mutableListOf<String>()
        var sendFails = false
        override suspend fun refresh(older: Boolean) = false
        override suspend fun send(text: String) { if (sendFails) throw DesktopRpcFailure("delivery_unknown") }
        override suspend fun choose(prompt: ConversationPrompt, index: Int) {}
        override suspend fun key(key: String) { keys.add(key) }
    }

    @Test fun completedStateAndConsumedQueueLeaveNoPermanentStatusRows() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repository = SessionRepository(context)
        val source = Source(ConversationPage(ConversationIdentity("pi", "s"), loaded = true, canSend = true, state = "running",
            pi = PiReaderState("thinking", "", true, "queued", emptyList(), null)))
        val host = ConversationHost("Pi", "Pi", true, true, "run", "pi-chrome")
        compose.setContent { MaterialTheme { ConversationView(source, host, repository, {}) {} } }
        try {
            compose.onNodeWithText(context.getString(R.string.pi_reader_queue_short), substring = true).assertIsDisplayed()
            compose.runOnIdle { source.state.value = source.state.value.copy(state = "finished",
                pi = source.state.value.pi!!.copy(phase = "finished", queued = false)) }
            compose.onNodeWithText(context.getString(R.string.pi_reader_queue_short), substring = true).assertDoesNotExist()
            compose.onNodeWithText("Pi · " + context.getString(R.string.state_finished)).assertDoesNotExist()
            compose.onNodeWithText(context.getString(R.string.pi_reader_sent)).assertDoesNotExist()
        } finally { repository.closeAll() }
    }

    @Test fun unknownDeliveryPersistsAcrossSuccessfulReadRefreshes() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repository = SessionRepository(context)
        val source = Source(ConversationPage(ConversationIdentity("pi", "s"), loaded = true, canSend = true, state = "finished"))
        source.sendFails = true
        val host = ConversationHost("Pi", "Pi", true, true, "done", "pi-error")
        compose.setContent { MaterialTheme { ConversationView(source, host, repository, {}) {} } }
        try {
            compose.onNode(hasSetTextAction()).performTextInput("Review the implementation")
            compose.onNodeWithContentDescription(context.getString(R.string.send)).performClick()
            compose.onNodeWithText(context.getString(R.string.chat_delivery_unknown)).assertIsDisplayed()
            compose.mainClock.advanceTimeBy(6000)
            compose.onNodeWithText(context.getString(R.string.chat_delivery_unknown)).assertIsDisplayed()
            compose.onNode(hasSetTextAction()).assertTextContains("Review the implementation")
        } finally { repository.closeAll() }
    }

    @Test fun thinkingIsVisibleWithoutCompletedTextAndStopWorks() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repository = SessionRepository(context)
        val source = Source(ConversationPage(ConversationIdentity("pi", "s"), loaded = true, canSend = true, state = "running",
            pi = PiReaderState("thinking", "", true, "queued", emptyList(), null)))
        val host = ConversationHost("Pi", "Pi", true, true, "running", "pi-test")
        compose.setContent { MaterialTheme { ConversationView(source, host, repository, {}) {} } }
        try {
            compose.onNodeWithText("Pi · Thinking…", substring = true).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.pi_reader_queue_short), substring = true).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.chat_interrupt)).performClick()
            compose.runOnIdle { assertEquals(listOf("Esc"), source.keys) }
        } finally { repository.closeAll() }
    }

    @Test fun readingHistoryIsNotMovedByNewOutputAndLatestButtonReturnsToBottom() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repository = SessionRepository(context)
        fun row(i: Int) = ConversationMessage("m$i", "user", "Message $i\nDetails $i", null, null, true, false)
        val source = Source(ConversationPage(ConversationIdentity("pi", "s"), loaded = true,
            messages = (0..30).map(::row), state = "finished"))
        val host = ConversationHost("Pi", "Pi", true, true, "finished", "pi-scroll")
        compose.setContent { MaterialTheme { ConversationView(source, host, repository, {}) {} } }
        try {
            compose.waitUntil(5000) { compose.onAllNodesWithTag("chat-row:m30").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("conversation-timeline").performScrollToIndex(0)
            compose.waitForIdle()
            compose.runOnIdle { source.state.value = source.state.value.copy(messages = (0..31).map(::row)) }
            compose.onNodeWithTag("chat-row:m0").assertIsDisplayed()
            compose.onNodeWithContentDescription(context.getString(R.string.chat_latest)).performClick()
            compose.onNodeWithTag("chat-row:m31").assertIsDisplayed()
        } finally { repository.closeAll() }
    }
}
