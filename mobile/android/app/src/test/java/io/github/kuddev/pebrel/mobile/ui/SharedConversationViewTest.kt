package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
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
class SharedConversationViewTest {
    @get:Rule val compose = createComposeRule()
    private class Source(kind: String) : ConversationSource {
        override val state = MutableStateFlow(ConversationPage(ConversationIdentity(kind, "s", 1), loaded = true,
            state = "running", tasks = ConversationTasks(listOf(PiTodo(1,"Verify code","in_progress","Verifying code")), false),
            messages = listOf(
                ConversationMessage("0","user","Review the change",null,null,true,false),
                ConversationMessage("1","assistant","Intermediate explanation",null,null,true,false),
                ConversationMessage("2","tool","{}","read","first",true,false),
                ConversationMessage("3","tool","{}","read","second",true,false),
                ConversationMessage("4","assistant","Final answer",null,null,true,false))))
        val choices = mutableListOf<Pair<String,Int>>()
        override suspend fun refresh(older: Boolean) = false
        override suspend fun send(text: String) {}
        override suspend fun choose(prompt: ConversationPrompt, index: Int) { choices += prompt.id to index }
        override suspend fun key(key: String) {}
    }

    @Test fun codexGetsTasksToolGroupsAndConservativeCompletionFold() = shared("codex")
    @Test fun claudeGetsTasksToolGroupsAndConservativeCompletionFold() = shared("claude")
    private fun shared(kind: String) {
        val repository = SessionRepository(ApplicationProvider.getApplicationContext())
        val source = Source(kind)
        compose.setContent { MaterialTheme {
            ConversationView(source, ConversationHost(kind, kind, true, true, "r", kind), repository, {}) {}
        } }
        try {
            compose.waitUntil(5000) { compose.onAllNodesWithText("Tools 2 · 2 done", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Tasks 0/1 · Verifying code").assertIsDisplayed()
            compose.runOnIdle { source.state.value = source.state.value.copy(state = "finished") }
            compose.onNodeWithText("View process", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Intermediate explanation").assertIsDisplayed()
            compose.onNodeWithText("Final answer").assertIsDisplayed()
            compose.onNodeWithText("Tools 2 · 2 done · read").assertDoesNotExist()
            compose.onNodeWithText("View process", substring = true).performClick()
            compose.onNodeWithText("Tools 2 · 2 done · read").assertIsDisplayed()
            val prompt = ConversationPrompt("current-question","Choose format",listOf("Markdown","Text"),0)
            compose.runOnIdle { source.state.value = source.state.value.copy(state = "waiting_input", prompt = prompt) }
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithText("Markdown").performClick()
            compose.runOnIdle { assertEquals(listOf("current-question" to 0), source.choices) }
            compose.onNodeWithText("Tasks 0/1 · Verifying code").assertDoesNotExist()
        } finally { repository.closeAll() }
    }
}
