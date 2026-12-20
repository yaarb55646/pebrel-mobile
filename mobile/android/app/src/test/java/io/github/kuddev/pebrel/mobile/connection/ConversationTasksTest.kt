package io.github.kuddev.pebrel.mobile.connection

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ConversationTasksTest {
    private fun tool(id: String, name: String, input: String, output: String = "OK", error: Boolean = false,
                     complete: Boolean = true, truncated: Boolean = false) =
        ConversationMessage(id, "tool", input, name, output, complete, truncated, error)

    @Test fun codexAndClaudeSnapshotsReplacePreviousStateAndSupportClear() {
        val first = tool("1", "functions.update_plan", """{"plan":[{"step":"Review","status":"completed"},{"step":"Build","status":"in_progress"}]}""")
        val next = tool("2", "TodoWrite", """{"todos":[{"content":"Check","status":"pending","activeForm":"Checking"}]}""")
        val state = conversationTasks(listOf(first), true)
        assertFalse(state.partial)
        assertEquals(listOf("completed", "in_progress"), state.tasks.map { it.status })
        assertEquals("Check", conversationTasks(listOf(first, next), true).tasks.single().subject)
        assertTrue(conversationTasks(listOf(first, tool("3", "update_plan", """{"plan":[]}""")), false).tasks.isEmpty())
    }

    @Test fun taskCreateUpdateDeleteKeepStableIdentityAndMarkMissingHistory() {
        val created = tool("1", "TaskCreate", """{"subject":"Review","activeForm":"Reviewing"}""", "Task #5 created successfully: Review")
        val updated = tool("2", "TaskUpdate", """{"taskId":"5","status":"in_progress"}""")
        val unknown = tool("3", "TaskUpdate", """{"taskId":"2","status":"completed"}""")
        val state = conversationTasks(listOf(created, updated, unknown), false)
        assertEquals("in_progress", state.tasks.single().status)
        assertTrue(state.partial)
        assertEquals(conversationTasks(listOf(created), false).tasks.single().id, state.tasks.single().id)
        val deleted = tool("4", "TaskUpdate", """{"taskId":"5","status":"deleted"}""")
        assertTrue(conversationTasks(listOf(created, updated, deleted), false).tasks.isEmpty())
    }

    @Test fun failedPendingTruncatedAndMalformedCallsCannotInventProgress() {
        val valid = tool("1", "TodoWrite", """{"todos":[{"content":"Check","status":"pending"}]}""")
        val clear = """{"todos":[]}"""
        val attempts = listOf(tool("2", "TodoWrite", clear, error = true),
            tool("3", "TodoWrite", clear, complete = false), tool("4", "TodoWrite", clear, truncated = true),
            tool("5", "TodoWrite", clear, """{"error":"denied"}"""),
            tool("6", "TodoWrite", """{"todos":[{"status":"completed"}]}"""))
        val result = conversationTasks(listOf(valid) + attempts, false)
        assertEquals("pending", result.tasks.single().status)
        assertTrue(result.partial)
    }

    @Test fun actualDesktopReadPopulatesTaskPanelForBothProvidersAndKeepsPromptIdentity() = runTest {
        for (kind in listOf("codex", "claude")) {
            val response = JSONObject("""{"identity":{"kind":"$kind","session_id":"s","epoch":2},
                "messages":[{"id":"10","role":"tool","text":"{\"plan\":[{\"step\":\"Review\",\"status\":\"in_progress\"}]}",
                "name":"update_plan","detail":"OK","complete":true,"truncated":false}],
                "revision":"r","before":null,"unchanged":false,"can_send":false,"state":"waiting_input",
                "prompt":{"id":"q","text":"Choose","options":["A","B"],"selected":0}}""")
            val requests = mutableListOf<Pair<String, JSONObject>>()
            val client = DesktopConversation(ConversationIdentity(kind, "s"), kind, ConversationCache(),
                request = { method, params -> requests += method to params
                    if (method == "conversation.read") response else JSONObject().put("accepted", true)
                }, availability = { null })
            client.refresh()
            assertEquals("Review", client.state.value.tasks!!.tasks.single().subject)
            client.choose(client.state.value.prompt!!, 1)
            assertEquals("conversation.choose", requests.last().first)
            assertEquals("q", requests.last().second.getString("prompt_id"))
            assertEquals(2, requests.last().second.getJSONObject("identity").getInt("epoch"))
        }
    }
}
