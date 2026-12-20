package io.github.kuddev.pebrel.mobile.connection

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PiConversationTest {
    private fun page(epoch: Int, text: String? = null) = JSONObject()
        .put("identity", JSONObject().put("kind", "pi").put("session_id", "native").put("epoch", epoch))
        .put("messages", JSONArray().apply {
            text?.let { put(JSONObject().put("id", "200").put("role", "assistant").put("text", it)
                .put("complete", true).put("truncated", false)) }
        }).put("unchanged", false).put("revision", "revision-$epoch").put("before", JSONObject.NULL)
        .put("can_send", true).put("state", "finished").put("truncated", false)

    @Test fun reopeningReplacesCachedBranchIncludingEmptyBranchAndPagination() = runTest {
        for (text in listOf("new branch", null)) {
            val cache = ConversationCache()
            cache.put("pane", ConversationPage(ConversationIdentity("pi", "native", 1),
                messages = listOf(ConversationMessage("100", "assistant", "old branch", null, null, true, false)),
                before = 90, truncated = true, loaded = true))
            val requests = mutableListOf<JSONObject>()
            val client = DesktopConversation(ConversationIdentity("pi", "native"), "pane", cache,
                request = { _, params -> requests += params; page(2, text) }, availability = { null })
            assertFalse(client.refresh(older = true))
            client.refresh()
            assertEquals(listOfNotNull(text), client.state.value.messages.map { it.text })
            assertNull(client.state.value.before)
            assertFalse(client.state.value.truncated)
            assertEquals(1, requests.size)
            assertFalse(requests.single().has("before"))
        }
    }

    @Test fun changedEpochIsRejectedAndCommandsCarryTheAuthoritativeEpoch() = runTest {
        var epoch = 1
        val writes = mutableListOf<JSONObject>()
        val client = DesktopConversation(ConversationIdentity("pi", "native"), "pane", ConversationCache(),
            request = { method, params ->
                if (method == "conversation.read") page(epoch, "answer")
                else { writes += params; JSONObject().put("accepted", true) }
            }, availability = { null })
        client.refresh()
        client.send("Explain the function")
        assertEquals(1, writes.single().getJSONObject("identity").getLong("epoch").toInt())
        client.refresh()
        assertTrue(client.state.value.canSend)
        epoch = 2
        val failure = runCatching { client.refresh() }.exceptionOrNull()
        assertTrue(failure is DesktopRpcFailure)
        assertEquals("conversation_identity_changed", (failure as DesktopRpcFailure).code)
        assertFalse(client.state.value.canSend)
    }
}
