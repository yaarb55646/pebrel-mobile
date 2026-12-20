package io.github.kuddev.pebrel.mobile.connection

/** Display only an Agent's terminal status carrying its own duration. Never derive
 * task state or an elapsed start from the time a phone opens the page. */
internal fun readerActivity(screen: String): String {
    val ansi = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
    val duration = Regex("\\(\\s*(?:\\d+h\\s*)?(?:\\d+m\\s*)?\\d+s(?:\\s|[·•)])")
    val prefix = Regex("^(?:[✻✶✽✢✳✺✹✷✸●•⠁-⣿]\\s*|Working\\b|Thinking\\b|正在)")
    return screen.lineSequence().toList().takeLast(24).map { it.replace(ansi, "").trim() }
        .lastOrNull { it.length <= 240 && prefix.containsMatchIn(it) && duration.containsMatchIn(it) }
        ?.replace(Regex("\\s*[·•]\\s*esc to interrupt.*$", RegexOption.IGNORE_CASE), ")").orEmpty()
}
