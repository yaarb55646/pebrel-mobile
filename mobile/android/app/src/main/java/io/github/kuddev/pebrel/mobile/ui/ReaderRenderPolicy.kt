package io.github.kuddev.pebrel.mobile.ui

/** Protect both incoming and outgoing native WebViews from backdrop recording and alpha layers. */
internal fun readerRouteUsesWebView(route: String): Boolean =
    route in setOf("conversation", "ssh_chat", "file", "sftp_file")

internal fun conversationCanSampleBackdrop(items: List<ChatItem>): Boolean = items.none {
    when (it) {
        is ChatItem.Assistant -> it.document.rich
        is ChatItem.Process -> !conversationCanSampleBackdrop(it.items)
        else -> false
    }
}
