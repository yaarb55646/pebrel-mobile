package io.github.kuddev.pebrel.mobile.connection

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONArray
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ReaderStatusTest {
    @Test fun contextUsesFooterPercentageNotCumulativeTokens() {
        val parsed = parseReaderStatus("codex", "Context\n84% left · Context 16% used · 15.9M used")
        assertEquals(16.0, parsed.contextUsedPercent!!, .001)
        assertNull(parseReaderStatus("codex", "15.9M used").contextUsedPercent)
        assertNull(parseReaderStatus("codex", "Context 120% used").contextUsedPercent)
    }
    @Test fun eachAgentHasConservativeContextFormats() {
        assertEquals(42.0, parseReaderStatus("claude", "Context: 42% · Opus").contextUsedPercent!!, .001)
        assertEquals(30.0, parseReaderStatus("pi", "↑12k ↓200 · $0.12 · 30.0%/200k · model").contextUsedPercent!!, .001)
        assertNull(parseReaderStatus("claude", "Build progress 42%").contextUsedPercent)
    }
    @Test fun errorsRemainObservationsAndPreserveRetryText() {
        val hint = parseReaderStatus("codex", "■ unexpected status 429 Too Many Requests\nReconnecting... 2/5").hint!!
        assertTrue(hint.text.contains("429"))
        assertTrue(hint.retrying)
        assertNull(parseReaderStatus("codex", "const error = 429;\n- error: deleted line\nDiscuss HTTP 429 in documentation").hint)
    }
    @Test fun completionRequiresACompleteAgentSummary() {
        val end = parseReaderStatus("codex", "─ Worked for 10m 1s • 20:45 ─").completion!!
        assertEquals(601L, end.seconds)
        assertEquals("20:45", end.clock)
        assertNull(parseReaderStatus("codex", "• Working (10m 1s • esc to interrupt)").completion)
        assertNull(parseReaderStatus("codex", "User example: Worked for 10m 1s").completion)
        assertNull(parseReaderStatus("codex", "Worked for 10m 1s").completion)
        assertNull(parseReaderStatus("codex", "Worked for 2h").completion)
    }
    @Test fun fencedExamplesCannotSupplyContextOrCompletion() {
        val parsed = parseReaderStatus("codex", "```\n─ Worked for 10m 1s • 20:45 ─\ncontext 89% used\n```")
        assertNull(parsed.contextUsedPercent)
        assertNull(parsed.completion)
        assertNull(parsed.hint)
        val withFooter = parseReaderStatus("codex", "```\ncontext 89% used\n```\nContext 16% used")
        assertEquals(16.0, withFooter.contextUsedPercent!!, .001)
    }
    @Test fun terminalColourNeverMakesOrdinaryReplyADiagnostic() {
        fun screen(text: String, flags: Int = 0) = JSONObject().put("version", 1).put("rows", JSONArray().put(
            JSONArray().put(JSONArray().put(text).put(1).put(-2).put(-257).put(flags))))
        val reply = "找到那条了：2026 年 12 月 4 日 10:39，在 pebrel 目录启动的 Pi，10:53 已退出。"
        assertNull(parseReaderStatus("pi", reply, readerRedLines(screen(reply))).hint)
        assertNull(parseReaderStatus("claude", "Request rejected", readerRedLines(screen("Request rejected"))).hint)
        assertNull(parseReaderStatus("codex", "- deleted content", readerRedLines(screen("- deleted content"))).hint)
        assertTrue(readerRedLines(screen("Hidden content", 32)).isEmpty())
    }
    @Test fun proseQuotedExamplesAndDiffDoNotLookLikeDiagnostics() {
        val examples = listOf(
            "Error handling should keep the draft.",
            "Error: in this example the response is illustrative.",
            "429 entries were scanned.",
            "Retrying the failed request is one option.",
            "Stream disconnected is the example label.",
            "> ■ unexpected status 429 Too Many Requests",
            "```text\n■ unexpected status 429 Too Many Requests\n```",
            "~~~text\n```\n■ unexpected status 429 Too Many Requests\n~~~",
            "diff --git a/x b/x\n-■ unexpected status 429 Too Many Requests\n+Reconnecting... 1/5",
        )
        for (text in examples) assertNull(text, parseReaderStatus("codex", text).hint)
        assertNull(parseReaderStatus("codex", "■ unexpected status 429 Too Many Requests\n\n• The answer is ready.").hint)
    }
    @Test fun nativeDisconnectAndRetryStillShow() {
        val disconnect = parseReaderStatus("codex", "■ stream disconnected before completion: An existing connection was forcibly closed").hint!!
        assertFalse(disconnect.retrying)
        assertTrue(disconnect.text.contains("disconnected"))
        assertTrue(parseReaderStatus("codex", "Reconnecting... 3/5").hint!!.retrying)
    }
    @Test fun completionDoesNotInventTimeOrReuseAnOldFooter() {
        fun page(state: String, last: String = "a", kind: String = "codex", elapsed: Long? = null, user: String = "u") =
            ConversationPage(ConversationIdentity(kind, "s"), loaded = true, state = state, elapsedSeconds = elapsed,
                messages = listOf(ConversationMessage(user, "user", "Question", null, null, true, false),
                    ConversationMessage(last, "assistant", "Answer", null, null, true, false)))
        val clock = ReaderTurnClock()
        val old = ReaderStatus(completion = ReaderCompletion(20, "10:00"))
        assertTrue(clock.observe(page("finished"), old).isEmpty())
        assertTrue(clock.observe(page("running"), old).isEmpty())
        assertTrue(clock.observe(page("finished"), old).isEmpty())
        val end = ReaderCompletion(601, "20:45")
        assertEquals(end, clock.observe(page("finished"), ReaderStatus(completion = end))["a"])
        clock.observe(page("running", "b", user = "u2"), ReaderStatus(completion = end))
        assertFalse(clock.observe(page("finished", "b", user = "u2"), ReaderStatus(completion = end)).containsKey("b"))
        val piClock = ReaderTurnClock()
        val pi = piClock.observe(page("finished", kind = "pi", elapsed = 61), ReaderStatus())
        assertEquals(ReaderCompletion(61), pi["a"])
        assertEquals(mapOf("c" to ReaderCompletion(61)), piClock.observe(page("finished", "c", "pi", 61), ReaderStatus()))
    }
}
