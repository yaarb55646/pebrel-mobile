package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.runtime.Immutable
import io.github.kuddev.pebrel.mobile.connection.ConversationMessage
import org.json.JSONArray
import org.json.JSONObject

internal enum class ToolKind { Shell, Read, Edit, Search, Web, Task, Todo, Question, Other }

/** Waiting means a call has no result while the Agent asks for an interaction, usually approval. */
internal enum class ToolState { Running, Waiting, Pending, Done, Failed }

@Immutable
internal data class AskedOption(val label: String, val description: String)

@Immutable
internal data class AskedQuestion(val header: String, val question: String, val options: List<AskedOption>,
                                  val multiple: Boolean)

/** One timeline row. Keys are the transcript's own message ids, so rows keep their state across reads. */
@Immutable
internal sealed interface ChatItem {
    val key: String

    data class User(override val key: String, val source: String, val document: ChatDocument,
                    val truncated: Boolean, val rawSource: String? = null) : ChatItem

    data class Assistant(override val key: String, val source: String, val document: ChatDocument,
                         val truncated: Boolean, val startsTurn: Boolean, val finalSource: String? = null) : ChatItem

    data class Thinking(override val key: String, val source: String, val truncated: Boolean) : ChatItem

    data class Tool(override val key: String, val kind: ToolKind, val name: String?, val summary: String,
                    val input: String, val output: String?, val state: ToolState, val truncated: Boolean) : ChatItem

    /** What one turn changed, after its last tool call. */
    data class Changes(override val key: String, val edits: Map<String, List<RecordedFileEdit>>,
                       val incomplete: Boolean) : ChatItem {
        val files: List<String> = edits.keys.toList()
    }

    /** A structured question shown natively. Answers stay with the desktop's prompt projection. */
    data class Question(override val key: String, val questions: List<AskedQuestion>, val answered: Boolean,
                        val result: String? = null, val async: Boolean = false) : ChatItem

    data class Tools(override val key: String, val tools: List<Tool>) : ChatItem
    data class Process(override val key: String, val items: List<ChatItem>, val answerKeys: Set<String>) : ChatItem
}

/** Rebuilds the timeline, parsing only messages whose text changed since [previous]. */
internal class ConversationTimelineBuilder(private val style: ChatMarkdownStyle) {
    private var documents: Map<String, Pair<String, ChatDocument>> = emptyMap()

    @Synchronized
    fun build(messages: List<ConversationMessage>, state: String, omitBlankRows: Boolean = false, kind: String = "",
              historyIncomplete: Boolean = false): List<ChatItem> {
        val parsed = HashMap<String, Pair<String, ChatDocument>>(messages.size)
        fun document(message: ConversationMessage): ChatDocument {
            val cached = documents[message.id]?.takeIf { it.first == message.text }?.second
            val result = cached ?: parseChatMarkdown(message.text, style)
            parsed[message.id] = message.text to result
            return result
        }
        var previousRole: String? = null
        val items = messages.mapNotNull { original ->
            val message = displayConversationMessage(original, kind)
            if (omitBlankRows && message.role in setOf("assistant", "thinking") && message.text.isBlank()) {
                return@mapNotNull null
            }
            val item = when (message.role) {
                "user" -> ChatItem.User(message.id, message.text, document(message), message.truncated,
                    original.text.takeIf { it != message.text })
                "thinking" -> ChatItem.Thinking(message.id, message.text, message.truncated)
                "assistant" -> ChatItem.Assistant(message.id, message.text, document(message), message.truncated,
                    startsTurn = previousRole != "assistant" && previousRole != "tool",
                    finalSource = message.source?.takeIf { message.finalReply })
                else -> if (kind == "codex") codexQuestion(message) ?: toolItem(message, state) else toolItem(message, state)
            }
            previousRole = message.role
            item
        }
        documents = parsed
        val rows = if (kind == "codex") items.filterIndexed { index, row ->
            val question = items.getOrNull(index - 1) as? ChatItem.Question
            row !is ChatItem.Assistant || question?.async != true || row.source.trim() != question.questions.joinToString("\n\n") { q ->
                q.question + q.options.joinToString("") { "\n- ${it.label}" }
            }
        } else items
        return withChanges(rows.distinctBy { it.key }, historyIncomplete,
            includeTail = state in setOf("finished", "failed", "idle"))
    }
}

/** A change card records completed file operations from a settled turn. */
internal fun withChanges(items: List<ChatItem>, historyIncomplete: Boolean = false, includeTail: Boolean = true): List<ChatItem> {
    val result = ArrayList<ChatItem>(items.size + 4)
    val edits = linkedMapOf<String, MutableList<RecordedFileEdit>>()
    var user: String? = null
    var firstEdit: String? = null
    var incomplete = historyIncomplete && items.firstOrNull() !is ChatItem.User
    fun close() {
        if (edits.isNotEmpty()) {
            val key = user?.let { "turn:$it" } ?: "partial:$firstEdit"
            result += ChatItem.Changes("changes:$key", edits.mapValues { (_, value) -> value.toList() }, incomplete)
        }
        edits.clear()
        firstEdit = null
        incomplete = false
    }
    for (item in items) {
        if (item is ChatItem.User && item.rawSource == null) {
            close()
            user = item.key
        }
        result.add(item)
        if (item is ChatItem.Tool) {
            if (item.kind == ToolKind.Edit) {
                val recorded = recordedFileEdits(item, normalized(item.name))
                if (recorded.isEmpty()) incomplete = true
                else {
                    if (firstEdit == null) firstEdit = item.key
                    for (edit in recorded) edits.getOrPut(edit.path) { mutableListOf() }.add(edit)
                }
            } else if (item.kind in setOf(ToolKind.Shell, ToolKind.Other, ToolKind.Task)) {
                incomplete = true
            }
        }
    }
    if (includeTail && (items.lastOrNull() as? ChatItem.Question)?.answered != false) close()
    return result
}

internal fun codexQuestion(message: ConversationMessage): ChatItem.Question? {
    if (message.role != "tool" || message.name != "request_user_input_async" || message.truncated || message.error) return null
    val questions = runCatching {
        val rows = JSONObject(message.text).getJSONArray("questions")
        require(rows.length() in 1..20)
        List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val title = (row.get("title") as String).trim()
            require(title.isNotEmpty())
            val choices = if (row.has("options")) row.getJSONArray("options") else JSONArray()
            require(choices.length() <= 50)
            AskedQuestion("", title, List(choices.length()) { n ->
                AskedOption((choices.get(n) as String).also { require(it.isNotBlank()) }, "")
            }, false)
        }
    }.getOrNull() ?: return null
    // The tool receipt confirms publication. Only the desktop TUI knows whether an answer is still accepted.
    return ChatItem.Question(message.id, questions, answered = false, async = true)
}

internal fun toolItem(message: ConversationMessage, conversationState: String): ChatItem {
    val kind = toolKind(message.name)
    if (kind == ToolKind.Question) {
        askedQuestions(message.text)?.let { return ChatItem.Question(message.id, it, message.complete, message.detail) }
    }
    val state = when {
        message.error -> ToolState.Failed
        message.complete -> ToolState.Done
        conversationState == "running" -> ToolState.Running
        conversationState == "waiting_input" || conversationState == "attention" -> ToolState.Waiting
        else -> ToolState.Pending
    }
    return ChatItem.Tool(message.id, kind, message.name, toolSummary(kind, message.text), message.text,
        message.detail, state, message.truncated)
}

private fun normalized(name: String?): String = name.orEmpty().substringAfterLast("__").substringAfterLast('.').lowercase().filter(Char::isLetterOrDigit)

/** Claude Code and Codex name the same capabilities differently; MCP tools keep their own names. */
internal fun toolKind(name: String?): ToolKind = when (normalized(name)) {
    "bash", "powershell", "shell", "localshell", "execcommand", "exec", "runcommand", "terminal", "writestdin", "bashoutput", "killshell" -> ToolKind.Shell
    "read", "readfile", "view", "notebookread", "readmanyfiles" -> ToolKind.Read
    "edit", "multiedit", "write", "writefile", "notebookedit", "applypatch", "strreplacebasededittool", "createfile" -> ToolKind.Edit
    "grep", "glob", "search", "find", "ls", "listdir", "listfiles", "codebasesearch", "filesearch" -> ToolKind.Search
    "webfetch", "websearch", "fetch", "browse", "websearchpreview" -> ToolKind.Web
    "task", "agent", "subagent", "spawnagent" -> ToolKind.Task
    "todo", "todowrite", "todoread", "updateplan", "taskcreate", "taskupdate", "tasklist", "taskget" -> ToolKind.Todo
    "askuserquestion", "requestuserinput" -> ToolKind.Question
    else -> ToolKind.Other
}

/** `mcp__server__tool` reads as `server · tool`; other names are shown as recorded. */
internal fun toolDisplayName(name: String?): String? {
    if (name == null || !name.startsWith("mcp__")) return name
    val parts = name.removePrefix("mcp__").split("__", limit = 2)
    return if (parts.size == 2) "${parts[0]} · ${parts[1]}" else name
}

private const val SUMMARY_LENGTH = 160

/** One line saying what the call acts on, taken from its own arguments. Never guessed from output. */
internal fun toolSummary(kind: ToolKind, input: String): String {
    val text = input.trim()
    val json = if (text.startsWith("{")) runCatching { JSONObject(text) }.getOrNull() else null
    fun field(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
        when (val value = json?.opt(key)) {
            is String -> value.takeIf(String::isNotBlank)
            is JSONArray -> (0 until value.length()).joinToString(" ") { value.optString(it) }.takeIf(String::isNotBlank)
            else -> null
        }
    }
    val summary = when (kind) {
        ToolKind.Shell -> field("command", "cmd", "script", "chars")
        ToolKind.Read -> field("file_path", "path", "notebook_path", "paths")
        ToolKind.Edit -> field("file_path", "path", "notebook_path") ?: patchFiles(json?.optString("input") ?: text)
        ToolKind.Search -> field("pattern", "query", "glob", "regex")?.let { pattern ->
            field("path")?.let { "$pattern · $it" } ?: pattern
        }
        ToolKind.Web -> field("url", "query")
        ToolKind.Task -> field("description", "prompt")
        ToolKind.Todo -> todoSummary(json)
        ToolKind.Question, ToolKind.Other -> null
    } ?: json?.let(::firstText) ?: text.takeUnless { it.startsWith("{") || it.startsWith("[") }
    return summary.orEmpty().lineSequence().map(String::trim).firstOrNull(String::isNotEmpty).orEmpty()
        .replace(Regex("\\s+"), " ").let { if (it.length > SUMMARY_LENGTH) it.take(SUMMARY_LENGTH - 1) + "…" else it }
}

private fun patchFiles(patch: String): String? = Regex("^\\*\\*\\* (?:Add|Update|Delete) File: (.+)$", RegexOption.MULTILINE)
    .findAll(patch).map { it.groupValues[1].trim() }.toList().takeIf { it.isNotEmpty() }?.joinToString(", ")

private fun todoSummary(json: JSONObject?): String? {
    val todos = json?.optJSONArray("todos") ?: json?.optJSONArray("plan") ?: return null
    val rows = (0 until todos.length()).mapNotNull { todos.optJSONObject(it) }
    val current = rows.firstOrNull { it.optString("status") == "in_progress" } ?: rows.firstOrNull()
    return current?.let { it.optString("content").ifBlank { it.optString("step") } }?.takeIf(String::isNotBlank)
}

private fun firstText(json: JSONObject): String? = json.keys().asSequence()
    .mapNotNull { key -> (json.opt(key) as? String)?.takeIf(String::isNotBlank) }.firstOrNull()

/** The AskUserQuestion arguments: `questions[{question, header, options[{label, description}], multiSelect}]`. */
internal fun askedQuestions(input: String): List<AskedQuestion>? {
    val root = runCatching { JSONObject(input.trim()) }.getOrNull() ?: return null
    val questions = root.optJSONArray("questions") ?: return null
    val parsed = (0 until questions.length()).mapNotNull { index ->
        val item = questions.optJSONObject(index) ?: return@mapNotNull null
        val text = item.optString("question").trim()
        if (text.isEmpty()) return@mapNotNull null
        val options = item.optJSONArray("options")
        AskedQuestion(item.optString("header").trim(), text,
            (0 until (options?.length() ?: 0)).mapNotNull { option ->
                when (val value = options?.opt(option)) {
                    is JSONObject -> value.optString("label").trim().takeIf(String::isNotEmpty)
                        ?.let { AskedOption(it, value.optString("description").trim()) }
                    is String -> value.trim().takeIf(String::isNotEmpty)?.let { AskedOption(it, "") }
                    else -> null
                }
            }, item.optBoolean("multiSelect"))
    }
    return parsed.takeIf { it.isNotEmpty() }
}

/**
 * A row signalling that the Agent is working when nothing else shows it: a running
 * call already has its own spinner, and a pending question needs the user instead.
 */
internal fun showsWorking(items: List<ChatItem>, state: String): Boolean {
    if (state != "running") return false
    val last = items.lastOrNull()
    return !(last is ChatItem.Tool && last.state == ToolState.Running)
}
