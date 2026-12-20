package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontFamily
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w360dp-h800dp")
class PiProcessTimelineTest {
    @get:Rule val compose = createComposeRule()
    private val style = ChatMarkdownStyle(Color.Blue, Color.LightGray, FontFamily.Monospace, "Image")
    private fun text(key: String, value: String, final: String? = null) =
        ChatItem.Assistant(key, value, parseChatMarkdown(value, style), false, false, final)
    private fun user(key: String = "user") = ChatItem.User(key, "Question", parseChatMarkdown("Question", style), false)
    private fun tool(key: String, state: ToolState = ToolState.Done) =
        ChatItem.Tool(key, ToolKind.Shell, "powershell", "Get-ChildItem", "{command}", "result-$key", state, false)
    private fun sequence() = listOf(user(), ChatItem.Thinking("thought", "Thought before tools", false),
        text("middle", "Intermediate explanation"), tool("a"), tool("b"),
        ChatItem.Thinking("thought2", "Thought after tools", false), text("end:0", "Final first block", "end"),
        text("end:1", "Final second block", "end"))

    @Test fun completedTurnPreservesAllFinalBlocksAndOriginalMixedSequence() {
        val original = sequence()
        val grouped = groupPiProcesses(original, "finished")
        val process = grouped.last() as ChatItem.Process
        assertEquals(setOf("end:0", "end:1"), process.answerKeys)
        assertEquals(original.drop(1), process.items)
        assertEquals(original, groupPiProcesses(original, "running"))
        assertEquals(original, groupPiProcesses(original, "waiting_input"))
        assertTrue(groupPiProcesses(original, "idle").last() is ChatItem.Process)
        assertEquals(original.drop(1), groupPiProcesses(original.drop(1), "finished")) // partial history: no known start
    }

    @Test fun missingFinalAndFailuresKeepEveryTextAndErrorVisible() {
        val original = listOf(user(), text("progress", "Already explained"),
            ChatItem.Thinking("t", "still working", false), tool("failed", ToolState.Failed))
        val process = groupPiProcesses(original, "failed").last() as ChatItem.Process
        assertTrue("progress" in process.answerKeys)
        assertTrue("failed" in process.answerKeys)
        assertEquals(original.drop(1), process.items)
        val oldFormat = listOf(user(), text("middle", "Progress"), tool("read"), text("answer", "Answer"))
        val historical = groupPiProcesses(oldFormat, "idle").last() as ChatItem.Process
        assertEquals(setOf("middle", "answer"), historical.answerKeys)
        val pending = listOf(user(), text("middle", "Progress"), tool("read", ToolState.Pending))
        assertEquals(pending, groupPiProcesses(pending, "idle"))
    }

    @Test fun adjacentToolsGroupWithoutCrossingTextOrLosingDuplicateNames() {
        val explanation = text("middle", "Explanation")
        val grouped = groupPiTools(listOf(tool("a"), tool("b"), explanation, tool("c")))
        assertEquals(listOf("a", "b"), (grouped[0] as ChatItem.Tools).tools.map { it.key })
        assertSame(explanation, grouped[1])
        assertEquals("c", grouped[2].key)
        assertEquals(ToolKind.Shell, toolKind("powershell"))
    }

    @Test fun completionCollapsesOnceAndUserCanReopenThroughRefreshes() {
        val items = mutableStateOf(sequence())
        val state = mutableStateOf("running")
        compose.setContent { MaterialTheme {
            val clipboard = rememberReaderClipboard("Pi") {}
            ChatTimeline(items.value, false, "", "Pi", rememberLazyListState(), PaddingValues(),
                false, false, {}, ChatActions(clipboard, {}, {}), compact = true, runState = state.value)
        } }
        compose.onAllNodesWithText("Show thinking").onFirst().performClick()
        compose.onNodeWithText("Thought before tools").assertExists()
        compose.runOnIdle { state.value = "finished" }
        compose.onNodeWithText("Thought before tools").assertDoesNotExist()
        compose.onNodeWithText("Intermediate explanation").assertDoesNotExist()
        compose.onNodeWithText("Final first block").assertIsDisplayed()
        compose.onNodeWithText("Final second block").assertIsDisplayed()
        compose.onNodeWithText("Process and intermediate replies", substring = true).performClick()
        compose.onNodeWithText("Intermediate explanation").assertExists()
        compose.runOnIdle { items.value = sequence().map { it } }
        compose.onNodeWithText("Intermediate explanation").assertExists()
    }
}
