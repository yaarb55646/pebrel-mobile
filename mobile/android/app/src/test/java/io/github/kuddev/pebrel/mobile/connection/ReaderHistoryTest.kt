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
class ReaderHistoryTest {
    private fun page(start: Int, end: Int, before: Int?) = JSONObject()
        .put("identity", JSONObject().put("kind", "codex").put("session_id", "history").put("epoch", 1))
        .put("messages", JSONArray().apply { for (i in start until end) put(JSONObject()
            .put("id", i.toString()).put("role", "assistant").put("text", "Message $i")
            .put("complete", true).put("truncated", false)) })
        .put("before", before ?: JSONObject.NULL).put("revision", "$start-$end")
        .put("state", "finished").put("can_send", true).put("unchanged", false)

    @Test fun earlierHistoryRemainsReachableAfterRecentWindowFills() = runTest {
        val requested = mutableListOf<Int>()
        val client = DesktopConversation(ConversationIdentity("codex", "history"), "history", ConversationCache(),
            request = { _, params ->
                val end = if (params.has("before")) params.getInt("before") else 960
                requested += end
                page((end - 160).coerceAtLeast(0), end, (end - 160).takeIf { it > 0 })
            }, availability = { null })
        client.refresh()
        repeat(5) { client.refresh(older = true) }
        assertEquals(listOf(960, 800, 640, 480, 320, 160), requested)
        assertEquals("Message 0", client.state.value.messages.first().text)
        assertNull(client.state.value.before)
        assertTrue(client.state.value.messages.size <= 640)
        // A live refresh must not replace the history the reader just selected.
        client.refresh()
        assertEquals("Message 0", client.state.value.messages.first().text)
    }

    @Test fun oversizedHistoryWindowCanAdvanceWithoutIncreasingMemoryLimit() = runTest {
        var request = 0
        val client = DesktopConversation(ConversationIdentity("codex", "history"), "history", ConversationCache(),
            request = { _, _ ->
                val end = 60 - request++ * 10
                page(end - 10, end, end - 10).apply {
                    val rows = getJSONArray("messages")
                    repeat(rows.length()) { rows.getJSONObject(it).put("text", "x".repeat(32 * 1024)) }
                }
            }, availability = { null })
        client.refresh()
        repeat(4) { client.refresh(older = true) }
        assertEquals("10", client.state.value.messages.first().id)
        assertEquals(10L, client.state.value.before)
        assertTrue(client.state.value.messages.sumOf { it.text.toByteArray().size } <= 1024 * 1024)
    }

    @Test fun reconnectGapDoesNotSilentlySpliceNonAdjacentHistory() = runTest {
        var calls = 0
        val client = DesktopConversation(ConversationIdentity("codex", "history"), "gap", ConversationCache(),
            request = { _, _ -> if (calls++ == 0) page(0, 10, null) else page(200, 210, 200) }, availability = { null })
        client.refresh()
        client.refresh()
        assertEquals((0..9).map(Int::toString), client.state.value.messages.map { it.id })
        assertTrue(client.state.value.hasNewer)
        client.latest()
        assertEquals((200..209).map(Int::toString), client.state.value.messages.map { it.id })
        assertEquals(200L, client.state.value.before)
        assertFalse(client.state.value.hasNewer)
    }

    @Test fun incomingOutputCannotEvictTheWindowWhileReadingHistory() = runTest {
        var calls = 0
        val client = DesktopConversation(ConversationIdentity("codex", "history"), "reading", ConversationCache(),
            request = { _, _ -> if (calls++ == 0) page(0, 640, null) else page(600, 760, 600) }, availability = { null })
        client.refresh()
        client.followLatest(false)
        client.refresh()
        assertEquals("0", client.state.value.messages.first().id)
        assertEquals("639", client.state.value.messages.last().id)
        assertTrue(client.state.value.hasNewer)
    }
}
