package io.github.kuddev.pebrel.mobile.ui

import io.github.kuddev.pebrel.mobile.connection.ConversationMessage
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class QuestionReplyDisplayTest {
    private val raw = """<send_user_message_question_reply>
        [{"answer":"选 A\n继续","question":"布局？","questionItemId":"opaque"},
         {"answer":"分别设置","question":"头像？","questionItemId":"opaque-2"}]
        </send_user_message_question_reply>""".trimIndent()
    @Test fun validCodexReplyShowsQuestionsAndAnswersButKeepsOriginal() {
        val message = ConversationMessage("same-id", "user", raw, null, null, true, false)
        val shown = displayConversationMessage(message, "codex")
        assertEquals("same-id", shown.id)
        assertTrue(shown.text.contains("布局？"))
        assertTrue(shown.text.contains("选 A"))
        assertFalse(shown.text.contains("opaque"))
        assertEquals(raw, message.text)
    }
    @Test fun malformedPartialAndLiteralCodeRemainUnchanged() {
        for (text in listOf(raw.dropLast(3), "```xml\n$raw\n```", "Example:\n$raw", raw.replace('"', '\''), raw.replace("\"answer\"", "\"missing\""))) {
            val message = ConversationMessage("id", "user", text, null, null, true, false)
            assertEquals(message, displayConversationMessage(message, "codex"))
        }
        val message = ConversationMessage("id", "user", raw, null, null, true, false)
        assertEquals(message, displayConversationMessage(message, "claude"))
        assertEquals(message.copy(truncated = true), displayConversationMessage(message.copy(truncated = true), "codex"))
    }
}
