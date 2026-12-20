package io.github.kuddev.pebrel.mobile.ui

import org.json.JSONObject

internal enum class FileEditKind { Added, Updated, Deleted, Moved, Written }

internal sealed interface RecordedEditContent {
    data class Patch(val text: String) : RecordedEditContent
    data class Replacement(val old: String, val new: String) : RecordedEditContent
    data class Written(val text: String) : RecordedEditContent
}

internal data class RecordedFileEdit(
    val path: String,
    val kind: FileEditKind,
    val content: RecordedEditContent? = null,
)

private val editToolNames = setOf("edit", "multiedit", "write", "writefile", "notebookedit", "applypatch",
    "strreplacebasededittool", "createfile")
private val failureLine = Regex(
    "^(?:Error:|Error applying patch|Failed to apply patch|apply_patch verification failed|Patch rejected|<tool_use_error>)",
    RegexOption.IGNORE_CASE,
)
private val exitCode = Regex("^(?:Process exited with code|Exit code:)\\s+(-?\\d+)\\b", RegexOption.MULTILINE)
private val successfulEditLine = Regex(
    "^(?:Success\\. Updated the following files:|Successfully (?:replaced|wrote|edited|updated|created)\\b|" +
        "The file .+ has been (?:updated|created|written)\\b|File (?:created|updated|written) successfully\\b)",
    RegexOption.IGNORE_CASE,
)
private val patchHeader = Regex("^\\*\\*\\* (Add|Update|Delete) File: (.+)$")
private const val MOVE_HEADER = "*** Move to: "

internal fun recordedFileEdits(tool: ChatItem.Tool, name: String): List<RecordedFileEdit> {
    if (name !in editToolNames || tool.truncated || tool.state != ToolState.Done || !successfulEditOutput(tool.output)) {
        return emptyList()
    }
    val args = tool.input.trim()
    val json = parseEditJson(args)
    if (name == "applypatch") {
        return patchEdits(json?.string("input", "patch") ?: args)
    }
    val arguments = json ?: return emptyList()
    val path = arguments.string("file_path", "path", "notebook_path")?.takeIf(::validEditPath) ?: return emptyList()
    return when (name) {
        "write", "writefile", "createfile" -> listOf(RecordedFileEdit(path,
            if (name == "createfile") FileEditKind.Added else FileEditKind.Written,
            arguments.string("content")?.let { RecordedEditContent.Written(it) }))
        else -> {
            val edits = arguments.optJSONArray("edits")
            if (edits == null) listOf(RecordedFileEdit(path, FileEditKind.Updated, replacement(arguments)))
            else (0 until edits.length()).map { index ->
                RecordedFileEdit(path, FileEditKind.Updated, edits.optJSONObject(index)?.let(::replacement))
            }.ifEmpty { listOf(RecordedFileEdit(path, FileEditKind.Updated)) }
        }
    }
}

private fun validEditPath(path: String): Boolean = path.isNotBlank() && '\u0000' !in path

private fun parseEditJson(text: String): JSONObject? =
    text.takeIf { it.startsWith('{') && it.endsWith('}') }?.let { runCatching { JSONObject(it) }.getOrNull() }

private fun JSONObject.string(vararg keys: String): String? = keys.firstNotNullOfOrNull { opt(it) as? String }

private fun replacement(args: JSONObject): RecordedEditContent.Replacement? {
    val old = args.string("old_string", "oldText", "old_text") ?: return null
    val new = args.string("new_string", "newText", "new_text") ?: return null
    return RecordedEditContent.Replacement(old, new)
}

private fun successfulEditOutput(output: String?): Boolean {
    if (output.isNullOrBlank()) return false
    val result = output.trim()
    if (failureLine.containsMatchIn(result)) return false
    val structured = parseEditJson(result)
    val code = structured?.opt("exit_code")?.let { it.toString().toIntOrNull() }
    if (structured?.opt("success") == false || structured?.opt("ok") == false ||
        structured?.opt("isError") == true || code != null && code != 0) return false
    val exitCodes = exitCode.findAll(result).map { it.groupValues[1].toIntOrNull() }.toList()
    if (exitCodes.isNotEmpty()) {
        return exitCodes.all { it == 0 }
    }
    return structured?.opt("success") == true || structured?.opt("ok") == true ||
        code == 0 || successfulEditLine.containsMatchIn(result)
}

private fun patchEdits(patch: String): List<RecordedFileEdit> {
    val lines = patch.trimEnd().lines()
    if (lines.firstOrNull() != "*** Begin Patch" || lines.lastOrNull() != "*** End Patch") return emptyList()
    val edits = ArrayList<RecordedFileEdit>()
    val end = lines.lastIndex
    var index = 1
    while (index < end) {
        val start = index
        val header = patchHeader.matchEntire(lines[index++]) ?: return emptyList()
        val path = header.groupValues[2].takeIf(::validEditPath) ?: return emptyList()
        val operation = when (header.groupValues[1]) {
            "Add" -> FileEditKind.Added
            "Delete" -> FileEditKind.Deleted
            else -> FileEditKind.Updated
        }
        val moved = if (operation == FileEditKind.Updated && index < end && lines[index].startsWith(MOVE_HEADER)) {
            lines[index++].removePrefix(MOVE_HEADER).takeIf(::validEditPath) ?: return emptyList()
        } else null
        while (index < end && !patchHeader.matches(lines[index])) index++
        val snippet = lines.subList(start, index).joinToString("\n")
        edits += RecordedFileEdit(moved ?: path, if (moved != null) FileEditKind.Moved else operation,
            RecordedEditContent.Patch(snippet))
    }
    return edits
}
