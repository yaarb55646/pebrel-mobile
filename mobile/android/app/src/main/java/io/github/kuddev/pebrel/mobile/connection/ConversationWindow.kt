package io.github.kuddev.pebrel.mobile.connection

/** A bounded browsing window, not a lifetime limit on accessible history. */
internal fun conversationWindow(messages: List<ConversationMessage>, keepOldest: Boolean): List<ConversationMessage> {
    var bytes = 0
    val kept = ArrayList<ConversationMessage>()
    val source = if (keepOldest) messages else messages.asReversed()
    for (message in source) {
        val size = message.text.toByteArray().size + (message.detail?.toByteArray()?.size ?: 0)
        if (kept.size == 640 || bytes + size > 1024 * 1024) break
        kept += message
        bytes += size
    }
    if (messages.isNotEmpty() && kept.isEmpty()) throw DesktopRpcFailure("conversation_history_limit")
    return if (keepOldest) kept else kept.asReversed()
}
