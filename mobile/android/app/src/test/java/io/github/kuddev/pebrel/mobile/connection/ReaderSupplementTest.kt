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
class ReaderSupplementTest {
    private val identity = ConversationIdentity("codex", "current", 4)
    private fun status(session: String = "current") = JSONObject().put("identity", identity.copy(session = session).json())
        .put("state", "running").put("can_send", false).put("prompt", JSONObject.NULL)

    @Test fun runningMessageUsesOneGuardedSubmissionAndWaitsForReceipt() = runTest {
        val sent = mutableListOf<Pair<String, JSONObject>>()
        sendReaderSupplement(identity, "Please also cover cancellation", { true },
            request = { method, _ -> if (method == "conversation.read") status() else JSONObject().put("text", "Working · esc to interrupt") },
            dispatch = { method, params, guard -> assertTrue(guard()); sent += method to params })
        assertEquals("pane.prompt", sent.single().first)
        assertEquals("Please also cover cancellation", sent.single().second.getString("text"))
        assertTrue(sent.single().second.getBoolean("submit"))
    }

    @Test fun replacedSessionAndVisibleQuestionNeverReceiveSupplement() = runTest {
        for (replaced in listOf(true, false)) {
            var writes = 0
            val error = runCatching { sendReaderSupplement(identity, "Continue", { true },
                request = { method, _ -> if (method == "conversation.read") status(if (replaced) "other" else "current")
                    else JSONObject().put("text", "Approval\n❯ 1. Allow\n  2. Deny") },
                dispatch = { _, _, _ -> writes++ }) }.exceptionOrNull() as DesktopRpcFailure
            assertEquals(if (replaced) "conversation_identity_changed" else "agent_busy", error.code)
            assertEquals(0, writes)
        }
    }

    @Test fun multilineCannotBecomeMultipleTerminalSubmissions() = runTest {
        var writes = 0
        val error = runCatching { sendReaderSupplement(identity, "first\nsecond", { true },
            request = { _, _ -> status() }, dispatch = { _, _, _ -> writes++ }) }.exceptionOrNull() as DesktopRpcFailure
        assertEquals("reader_supplement_multiline", error.code)
        assertEquals(0, writes)
    }

    @Test fun uncertainReceiptIsNotRetried() = runTest {
        var writes = 0
        val error = runCatching { sendReaderSupplement(identity, "Check the boundary", { true },
            request = { method, _ -> if (method == "conversation.read") status() else JSONObject().put("text", "Working") },
            dispatch = { _, _, _ -> writes++; throw java.io.IOException("lost reply") }) }.exceptionOrNull() as DesktopRpcFailure
        assertEquals("delivery_unknown", error.code)
        assertEquals(1, writes)
    }

    @Test fun runningReadEnablesSupplementWithoutGrantingCachedInputPermission() = runTest {
        val cache = ConversationCache()
        val sent = mutableListOf<String>()
        fun source() = DesktopConversation(identity, "supplement", cache,
            request = { _, _ -> status().put("unchanged", false).put("messages", org.json.JSONArray())
                .put("revision", "one").put("before", JSONObject.NULL) }, availability = { null },
            readActivity = false, supplement = { target, text -> assertEquals(identity, target); sent += text })
        val client = source()
        client.refresh()
        assertTrue(client.state.value.canSend)
        assertTrue(client.state.value.terminalSupplement)
        client.send("Also check keyboard input")
        assertEquals(listOf("Also check keyboard input"), sent)
        assertFalse(client.state.value.canSend)
        assertFalse(source().state.value.canSend)
    }
}
