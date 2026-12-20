package io.github.kuddev.pebrel.mobile.session

/** Reading intent is independent of connection authorization and contains no message bodies. */
internal data class ReaderBookmark(val message: String?, val offset: Int, val following: Boolean)

internal class ReaderBookmarks {
    private val entries = linkedMapOf<String, ReaderBookmark>()
    @Synchronized fun get(identity: String) = entries[identity]
    @Synchronized fun put(identity: String, bookmark: ReaderBookmark) {
        entries.remove(identity)
        entries[identity] = bookmark
        while (entries.size > 8) entries.remove(entries.keys.first())
    }
    @Synchronized fun clear() = entries.clear()
}
