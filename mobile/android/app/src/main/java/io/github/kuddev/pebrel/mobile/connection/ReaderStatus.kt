package io.github.kuddev.pebrel.mobile.connection

import org.json.JSONObject

/** A terminal observation, never a source of task state or input permission. */
data class ReaderHint(val text: String, val retrying: Boolean = false)
data class ReaderCompletion(val seconds: Long, val clock: String? = null)
data class ReaderStatus(val contextUsedPercent: Double? = null, val hint: ReaderHint? = null,
                        val completion: ReaderCompletion? = null, val activity: String = "")

private val ansiStatus = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
private val statusFence = Regex("^(`{3,}|~{3,})(.*)$")
private val codexRetry = Regex("Reconnecting(?:\\.\\.\\.|…) \\d{1,2}/\\d{1,2}(?:\\s*\\(.+\\))?", RegexOption.IGNORE_CASE)
private val retryCountdown = Regex(
    "Retrying in \\d+(?:\\.\\d+)?s \\(attempt \\d+ (?:of \\d+|/ \\d+)\\)(?:[.…]+)?",
    RegexOption.IGNORE_CASE,
)
private val codexError = Regex(
    "■\\s+(?:unexpected status [45]\\d{2}(?:[ :].*)?|stream disconnected before completion(?:: .+)?|stream error: .+)",
    RegexOption.IGNORE_CASE,
)
private val claudeError = Regex(
    "API Error: [45]\\d{2}(?:\\s+\\{.*|\\s+(?:Too Many Requests|Unauthorized|Overloaded|Internal Server Error))?",
    RegexOption.IGNORE_CASE,
)
private val piError = Regex(
    "Error: [45]\\d{2} (?:status code \\(no body\\)|Too Many Requests|Unauthorized|Overloaded|Internal Server Error)",
    RegexOption.IGNORE_CASE,
)

/** Ignore quoted/code samples before checking the terminal's literal status formats. */
private fun statusLines(text: String): List<String> {
    var fence: String? = null
    var diff = false
    return text.lineSequence().map { raw ->
        val visible = raw.replace(ansiStatus, "")
        val line = visible.trim().take(600)
        val delimiter = statusFence.matchEntire(line)
        val open = fence
        when {
            open != null -> {
                val marker = delimiter?.groupValues?.get(1)
                if (marker != null && marker.first() == open.first() && marker.length >= open.length &&
                    delimiter.groupValues[2].isBlank()) fence = null
                ""
            }
            delimiter != null -> { fence = delimiter.groupValues[1]; "" }
            line.startsWith("diff --git ") || line.startsWith("@@") || line.startsWith("--- ") -> {
                diff = true
                ""
            }
            diff && visible.firstOrNull() in listOf(' ', '+', '-', '\\') -> ""
            else -> {
                diff = false
                line.takeUnless { it.startsWith("-") || it.startsWith("+") || it.startsWith(">") || it.startsWith("›") }.orEmpty()
            }
        }
    }.takeLastLines(40)
}

private fun readerHint(kind: String, lines: List<String>): ReaderHint? {
    val error = when (kind) {
        "codex" -> codexError
        "claude" -> claudeError
        else -> piError
    }
    val retry = if (kind == "codex") codexRetry else retryCountdown
    // A following answer supersedes old diagnostics still present in terminal scrollback.
    val start = lines.indexOfLast { it.startsWith("• ") || it.startsWith("⏺ ") } + 1
    val diagnostics = lines.drop(start).filter { error.matches(it) || retry.matches(it) }.takeLast(3)
    if (diagnostics.isEmpty()) return null
    return ReaderHint(diagnostics.joinToString("\n").take(1200), retrying = retry.matches(diagnostics.last()))
}

@Suppress("UNUSED_PARAMETER") // Older callers supply screen colours. They do not determine diagnostics.
internal fun parseReaderStatus(kind: String, text: String, redLines: List<String> = emptyList()): ReaderStatus {
    if (kind !in setOf("codex", "claude", "pi")) return ReaderStatus()
    val outsideExamples = statusLines(text)
    val footer = outsideExamples.takeLast(8).joinToString(" ")
    val context = Regex("context(?:\\s+(?:window|usage|used))?\\s*[:：]?\\s*(\\d{1,3}(?:\\.\\d+)?)\\s*%(?:\\s*(left|remaining|used))?", RegexOption.IGNORE_CASE)
        .findAll(footer).lastOrNull()
    val used = context?.let { match -> match.groupValues[1].toDoubleOrNull()?.takeIf { it in 0.0..100.0 }
        ?.let { if (match.groupValues[2].lowercase() in setOf("left", "remaining")) 100 - it else it } }
        ?: if (kind == "pi") Regex("(?:^|[ ·│|])([0-9]{1,3}(?:\\.[0-9]+)?)%/[0-9]+(?:\\.[0-9]+)?[kKmM](?:\\s|$)")
            .find(footer)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it in 0.0..100.0 } else null
    val hint = readerHint(kind, outsideExamples)
    val completion = outsideExamples.mapNotNull { line ->
        if (kind == "codex" && !line.startsWith('─') && !line.startsWith('━')) return@mapNotNull null
        if (kind == "claude" && (line.firstOrNull() ?: ' ') !in "✻✶✽✢✳") return@mapNotNull null
        if (kind == "pi") return@mapNotNull null
        val summary = line.trim('─', '━', ' ', '✻', '✶', '✽', '✢', '✳')
        val match = Regex("^(?:Worked for|[A-Za-z]+ for|耗时)\\s+(?:(\\d{1,3})h\\s+)?(?:(\\d{1,3})m\\s+)?(\\d{1,2})s(?:\\s*[·•]\\s*([0-2]\\d:[0-5]\\d))?$", RegexOption.IGNORE_CASE).matchEntire(summary)
            ?: return@mapNotNull null
        // Only known status verbs; don't mistake prose such as 'Wait for' for a completed turn.
        if (!Regex("^(?:Worked|Baked|Brewed|Churned|Cogitated|Cooked|Crunched|Sautéed|Worked|耗时)", RegexOption.IGNORE_CASE).containsMatchIn(summary)) return@mapNotNull null
        val seconds = (match.groupValues[1].toLongOrNull() ?: 0) * 3600 +
            (match.groupValues[2].toLongOrNull() ?: 0) * 60 + match.groupValues[3].toLong()
        val clock = match.groupValues[4].takeIf { it.isNotEmpty() && it.substringBefore(':').toInt() < 24 }
        ReaderCompletion(seconds, clock)
    }.lastOrNull()
    return ReaderStatus(used, hint, completion, readerActivity(text))
}

private fun Sequence<String>.takeLastLines(count: Int): List<String> = toList().takeLast(count)

/** Read colour from bounded cells already supplied by the desktop; no screenshot/OCR. */
internal fun readerRedLines(screen: JSONObject?): List<String> = runCatching {
    if (screen == null || screen.optInt("version") != 1) return emptyList()
    val rows = screen.optJSONArray("rows") ?: return emptyList()
    if (rows.length() > 200) return emptyList()
    val palette = mutableMapOf(1 to 0xcc4444L, 9 to 0xff5555L)
    screen.optJSONArray("palette")?.let { values ->
        for (i in 0 until minOf(values.length(), 269)) values.optJSONArray(i)?.let { pair ->
            if (pair.length() == 2) palette[pair.optInt(0)] = pair.optLong(1)
        }
    }
    fun red(raw: Long): Boolean {
        val index = (-raw - 1).toInt()
        if (raw < 0 && index in setOf(1, 9, 260)) return true
        val rgb = if (raw < 0) palette[index] ?: return false else raw
        val r = (rgb shr 16 and 255).toInt(); val g = (rgb shr 8 and 255).toInt(); val b = (rgb and 255).toInt()
        return r >= 130 && r > g * 1.35 && r > b * 1.25
    }
    buildList {
        for (y in maxOf(0, rows.length() - 40) until rows.length()) {
            val row = rows.optJSONArray(y) ?: continue
            if (row.length() > 400) continue
            val text = StringBuilder(); var coloured = 0; var letters = 0
            for (x in 0 until row.length()) row.optJSONArray(x)?.let { cell ->
                if (cell.length() != 5) return@let
                val glyph = cell.optString(0).take(64)
                text.append(glyph)
                val n = glyph.count { !it.isWhitespace() }
                letters += n
                if (red(cell.optLong(2)) && cell.optInt(4) and 32 == 0) coloured += n
            }
            if (coloured >= 4 && coloured * 2 >= letters) add(text.toString().take(600))
        }
    }
}.getOrDefault(emptyList())

/** Keeps only observed, attributable completions. Missing starts are never timed by the phone. */
internal class ReaderTurnClock {
    private var working = false
    private var previousState = "unknown"
    private var user: String? = null
    private var baseline: ReaderCompletion? = null
    private val turns = linkedMapOf<String, Pair<String, ReaderCompletion>>()
    fun observe(page: ConversationPage, status: ReaderStatus): Map<String, ReaderCompletion> {
        val currentUser = page.messages.lastOrNull { it.role == "user" }?.id
        if (page.state !in setOf("running", "waiting_input", "attention", "finished", "failed", "idle")) {
            working = false; user = null; baseline = null
        }
        if (page.state == "running" && previousState !in setOf("running", "waiting_input", "attention")) {
            working = true; user = currentUser; baseline = status.completion
        }
        previousState = page.state
        val end = page.state in setOf("finished", "failed") || (working && page.state == "idle")
        val anchor = page.messages.lastOrNull()?.takeIf { it.role != "user" }?.id
        if (end && anchor != null && page.loaded && currentUser != null) {
            val completion = if (page.identity.kind == "pi" && page.elapsedSeconds != null)
                ReaderCompletion(page.elapsedSeconds)
            else turns[currentUser]?.second ?: status.completion?.takeIf { working && user == currentUser && it != baseline }
            if (completion != null) {
                turns[currentUser] = anchor to completion
                working = false
                while (turns.size > 64) turns.remove(turns.keys.first())
            }
        }
        return turns.values.associate { it }
    }
}
