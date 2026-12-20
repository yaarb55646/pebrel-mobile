package io.github.kuddev.pebrel.mobile.ui

import io.github.kuddev.pebrel.mobile.connection.ConversationMessage
import kotlinx.serialization.json.*

/** Only a complete Codex user envelope is presentation data; the original remains untouched. */
internal fun displayConversationMessage(message: ConversationMessage, kind: String): ConversationMessage {
    if (kind != "codex" || message.role != "user" || message.truncated || !message.complete) return message
    val source = message.text.trim()
    val start = "<send_user_message_question_reply>"
    val end = "</send_user_message_question_reply>"
    if (!source.startsWith(start) || !source.endsWith(end) || source.length > 64 * 1024) return message
    val body = source.substring(start.length, source.length - end.length).trim()
    val formatted = runCatching {
        val value = Json.parseToJsonElement(body)
        val rows = when (value) {
            is JsonArray -> value.map { it.jsonObject }
            is JsonObject -> listOf(value)
            else -> error("not an answer")
        }
        require(rows.size in 1..20)
        rows.joinToString("\n\n") { row ->
            require(listOf("question", "answer", "questionItemId").all { (row[it] as? JsonPrimitive)?.isString == true })
            val question = row.getValue("question").jsonPrimitive.content
            val answer = row.getValue("answer").jsonPrimitive.content
            require(question.isNotBlank() && answer.isNotBlank())
            question.lineSequence().joinToString("\n") { "> $it" } + "\n\n" + answer
        }
    }.getOrNull() ?: return message
    return message.copy(text = formatted)
}
